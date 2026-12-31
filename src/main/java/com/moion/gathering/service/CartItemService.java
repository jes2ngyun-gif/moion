package com.moion.gathering.service;

import com.moion.gathering.domain.DraftAmounts;
import com.moion.gathering.domain.DraftAmounts.Draft;
import com.moion.gathering.dto.CartItemQuantityResponse;
import com.moion.gathering.dto.CartItemRemovalResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.CartRepository.MenuRow;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.service.EditingGatheringGuard.EditingGathering;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.global.api.InvalidInputException;
import com.moion.timeslot.config.StoreProperties;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 공동 장바구니 편집. 메뉴, 다시 확인할 사람의 재확인 기준, 분담안(주문 내용) 버전을 함께 저장한다
@Service
public class CartItemService {

    private static final String TOTAL_TOO_LARGE = "주문할 수 있는 금액을 넘는 수량입니다.";

    private final EditingGatheringGuard guard;
    private final CartRepository carts;
    private final ParticipationRepository participations;
    private final GatheringRepository gatherings;
    private final StoreProperties store;
    private final Clock clock;

    public CartItemService(EditingGatheringGuard guard, CartRepository carts, ParticipationRepository participations,
                           GatheringRepository gatherings, StoreProperties store, Clock clock) {
        this.guard = guard;
        this.carts = carts;
        this.participations = participations;
        this.gatherings = gatherings;
        this.store = store;
        this.clock = clock;
    }

    // READ_COMMITTED라야 잠금을 기다리는 동안 커밋된 참여와 편집이 다음 조회에 보인다
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CartItemQuantityResponse changeQuantity(long memberId, long gatheringId, long menuId, int quantity,
                                                   int draftRevision) {
        EditingGathering editing = guard.lock(memberId, gatheringId, draftRevision);

        // 1. 담긴 메뉴와 이번 메뉴의 단가가 계산 도중 바뀌지 않게 잡아 두고 자격을 확인한다
        Map<Long, Integer> quantities = carts.findQuantities(gatheringId);
        Map<Long, MenuRow> menus = lockMenus(quantities.keySet(), Set.of(menuId));
        MenuRow menu = requireOrderable(menus.get(menuId));

        // 2. 이미 그 수량이면 아무것도 쓰지 않는다. 수정한 사람과 시각도 그대로 둔다
        long oldTotal = carts.currentTotal(gatheringId, store.id());
        Integer oldQuantity = quantities.get(menuId);
        if (oldQuantity != null && oldQuantity == quantity) {
            return new CartItemQuantityResponse(gatheringId, menuId, quantity, menu.price(), oldTotal, draftRevision);
        }

        // 3. 저장하기 전에 새 합계를 계산해 본다. 시각은 잠금 대기가 끝난 지금 읽는다
        long expectedTotal = totalAfter(oldTotal, menu.price(), oldQuantity == null ? 0 : oldQuantity, quantity);
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        if (oldQuantity == null) {
            carts.insertItem(gatheringId, menuId, quantity, memberId, now);
        } else {
            carts.updateQuantity(gatheringId, menuId, quantity, memberId, now);
        }

        // 4. 저장된 장바구니를 다시 더해 응답과 분담 계산에 쓴다
        long newTotal = savedTotal(gatheringId, expectedTotal);
        int newRevision = saveNewDraft(editing, oldTotal, newTotal);
        return new CartItemQuantityResponse(gatheringId, menuId, quantity, menu.price(), newTotal, newRevision);
    }

    // 누가 담았든 현재 참여자가 뺄 수 있다. 마지막 메뉴를 빼면 0원이 되고 계속 편집할 수 있다
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CartItemRemovalResponse removeItem(long memberId, long gatheringId, long menuId, int draftRevision) {
        EditingGathering editing = guard.lock(memberId, gatheringId, draftRevision);

        // 1. 담긴 메뉴의 단가만 잡아 둔다. 판매가 중지된 메뉴도 뺄 수 있어야 해서 담을 수 있는 메뉴인지는 보지 않는다
        Map<Long, Integer> quantities = carts.findQuantities(gatheringId);
        Map<Long, MenuRow> menus = lockMenus(quantities.keySet(), Set.of());
        long oldTotal = carts.currentTotal(gatheringId, store.id());

        // 2. 담겨 있지 않으면 이미 뺀 것과 같다. 아무것도 쓰지 않고 지금 합계와 버전을 답한다
        Integer quantity = quantities.get(menuId);
        if (quantity == null) {
            return new CartItemRemovalResponse(gatheringId, menuId, oldTotal, draftRevision);
        }

        // 3. 한 줄을 지우고, 남은 장바구니를 다시 더해 새 버전으로 저장한다
        long removedAmount = Math.multiplyExact(menus.get(menuId).price(), (long) quantity);
        carts.deleteItem(gatheringId, menuId);
        long newTotal = savedTotal(gatheringId, Math.subtractExact(oldTotal, removedAmount));
        int newRevision = saveNewDraft(editing, oldTotal, newTotal);
        return new CartItemRemovalResponse(gatheringId, menuId, newTotal, newRevision);
    }

    // DB에 남은 장바구니를 다시 더한다. 미리 계산한 금액과 다르면 저장하지 않고 멈춘다
    private long savedTotal(long gatheringId, long expectedTotal) {
        long total = carts.currentTotal(gatheringId, store.id());
        if (total != expectedTotal) {
            throw new IllegalStateException("저장한 장바구니의 합계가 계산과 다릅니다. gatheringId=" + gatheringId);
        }
        return total;
    }

    // 금액이나 동의할 내용이 달라진 사람만 새 버전부터 다시 확인하게 하고, 분담안(주문 내용) 버전을 1 올린다
    private int saveNewDraft(EditingGathering editing, long oldTotal, long newTotal) {
        LockedGathering gathering = editing.gathering();
        int newRevision = Math.incrementExact(gathering.draftRevision());
        List<Long> changed = DraftAmounts.membersToReconfirm(gathering.hostMemberId(),
                new Draft(oldTotal, editing.visitorsByMember(), editing.unitsByMember()),
                new Draft(newTotal, editing.visitorsByMember(), editing.unitsByMember()));
        if (!changed.isEmpty()) {
            participations.requireReconfirm(gathering.id(), changed, newRevision);
        }
        gatherings.updateDraftRevision(gathering.id(), gathering.draftRevision(), newRevision);
        return newRevision;
    }

    // 이미 담긴 메뉴가 없어졌거나 다른 매장 것이면 데이터가 잘못된 것이다. 그 줄만 빼고 더하지 않고 멈춘다
    private Map<Long, MenuRow> lockMenus(Set<Long> menuIdsInCart, Set<Long> newMenuIds) {
        TreeSet<Long> menuIds = new TreeSet<>(menuIdsInCart);
        menuIds.addAll(newMenuIds);
        // 빈 장바구니에서 빼는 요청이면 잡아 둘 메뉴가 없다. 빈 목록으로 만든 IN ()은 SQL 오류다
        if (menuIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, MenuRow> menus = carts.lockMenus(menuIds).stream()
                .collect(Collectors.toMap(MenuRow::id, menu -> menu));
        for (long inCart : menuIdsInCart) {
            MenuRow menu = menus.get(inCart);
            if (menu == null || menu.storeId() != store.id() || menu.price() < 0) {
                throw new IllegalStateException("장바구니에 잘못된 메뉴가 있습니다. menuId=" + inCart);
            }
        }
        return menus;
    }

    private MenuRow requireOrderable(MenuRow menu) {
        if (menu == null || menu.storeId() != store.id()) {
            throw new BusinessException(ErrorCode.MENU_NOT_FOUND);
        }
        if (!menu.isOrderable()) {
            throw new BusinessException(ErrorCode.MENU_NOT_PREORDERABLE);
        }
        if (menu.price() < 0) {
            throw new IllegalStateException("메뉴 단가가 음수입니다. menuId=" + menu.id());
        }
        return menu;
    }

    // Exact 메서드는 long 범위를 넘으면 엉뚱한 음수를 돌려주지 않고 예외를 던진다
    private static long totalAfter(long oldTotal, long price, int oldQuantity, int newQuantity) {
        long others = Math.subtractExact(oldTotal, Math.multiplyExact(price, (long) oldQuantity));
        try {
            return Math.addExact(others, Math.multiplyExact(price, (long) newQuantity));
        } catch (ArithmeticException tooLarge) {
            throw new InvalidInputException("quantity", TOTAL_TOO_LARGE);
        }
    }
}

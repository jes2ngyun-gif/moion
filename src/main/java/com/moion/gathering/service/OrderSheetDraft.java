package com.moion.gathering.service;

import com.moion.gathering.domain.AmountConfirmation;
import com.moion.gathering.domain.ConfirmationPolicy;
import com.moion.gathering.domain.DraftAmounts;
import com.moion.gathering.domain.ShareExclusion;
import com.moion.gathering.repository.CartRepository.MenuRow;
import com.moion.gathering.repository.ConfirmationRepository.MemberConfirmation;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.global.api.ErrorDetails.UnavailableMenu;
import org.springframework.security.core.parameters.P;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 저장하기 전에 미리 계산해 본 주문서. 잠가 둔 모임·명단·메뉴로만 계산하고 DB를 부르지 않는다
// 한 번 계산하면 바뀌지 않는다. 검사한 금액과 저장하는 금액이 달라질 수 없다
record OrderSheetDraft(LockedGathering gathering, List<CurrentMember> members, int visitorCount, int shareCount,
                       long totalAmount, List<Item> items, Map<Long, Long> amounts,
                       Map<Long, ShareExclusion> exclusions) {

    OrderSheetDraft {
        members = List.copyOf(members);
        items = List.copyOf(items);
        amounts = Map.copyOf(amounts);
        exclusions = Map.copyOf(exclusions);
    }

    // 담은 뒤에 선주문할 수 없게 된 메뉴를 하나도 빠뜨리지 않고 찾는다. 비어 있을 때만 주문서를 계산할 수 있다
    // quantities는 담은 메뉴 번호별 수량, menus는 그 번호로 잠근 메뉴(번호 오름차순)다. 결과도 같은 순서다
    static List<UnavailableMenu> findUnavailableMenus(long gatheringId, Map<Long, Integer> quantities,
                                                      List<MenuRow> menus, long storeId) {
        // 다른 매장의 메뉴 이름이 손님에게 나가지 않게 이 매장 것인지부터 본다
        requireValidCart(gatheringId, quantities, menus, storeId);
        return menus.stream()
                .filter(menu -> !menu.isOrderable())
                .map(menu -> new UnavailableMenu(menu.id(), menu.name()))
                .toList();
    }

    static OrderSheetDraft calculate(LockedGathering gathering, List<CurrentMember> members,
                                     Map<Long, Integer> quantities, List<MenuRow> menus, long storeId) {
        // 1. 담은 메뉴가 모두 있고 이 매장 것이며 주문할 수 있어야 한다. 잘못된 줄만 빼고 더 싼 주문서를 만들지 않는다
        if (!findUnavailableMenus(gathering.id(), quantities, menus, storeId).isEmpty()) {
            throw new IllegalStateException("선주문할 수 없는 메뉴로 주문서를 계산하려 했습니다. gatheringId="
                    + gathering.id());
        }

        // 2. 품목 사본과 총액을 같은 목록에서 만든다. Exact 메서드는 long 범위를 넘으면 예외를 던진다
        List<Item> items = new ArrayList<>();
        long total = 0;
        for (MenuRow menu : menus) {
            int quantity = quantities.get(menu.id());
            long lineAmount = Math.multiplyExact(menu.price(), (long) quantity);
            items.add(new Item(menu.id(), menu.name(), menu.price(), quantity, lineAmount));
            total = Math.addExact(total, lineAmount);
        }

        // 3. 최종 확인 화면과 같은 계산으로 나눈다. 분담에서 뺀 동반인도 방문 인원에는 들어간다
        Map<Long, Integer> visitors = new HashMap<>();
        Map<Long, Integer> units = new HashMap<>();
        for (CurrentMember member : members) {
            visitors.put(member.memberId(), member.visitorCount());
            units.put(member.memberId(), member.shareUnits());
        }
        long hostId = gathering.hostMemberId();
        return new OrderSheetDraft(gathering, members, sum(visitors), sum(units), total, items,
                DraftAmounts.split(total, hostId, units),
                DraftAmounts.shareExclusions(total, hostId, visitors, units));
    }

    // 카드로 결제할 수 없는 금액을 내게 되는 회원. 나머지 원까지 예약자에게 더한 최종 금액으로 본다
    List<Long> ineligibleMemberIds(Long minimumChargeAmount) {
        return amounts.entrySet().stream()
                .filter(entry -> !ConfirmationPolicy.isChargeable(entry.getValue(), minimumChargeAmount))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    // 전원이 지금 금액을 확인했는지 본다. 한 명이라도 빠지면 결제자 목록을 비워 주문서를 만들 수 없게 한다
    Checked checkConfirmations(List<MemberConfirmation> rows) {
        CurrentRoster.requireSameMembers(members, rows, gathering.id());
        Map<Long, Integer> units = new HashMap<>();
        for (CurrentMember member : members) {
            units.put(member.memberId(), member.shareUnits());
        }

        List<Long> missing = new ArrayList<>();
        List<Payer> payers = new ArrayList<>();
        for (MemberConfirmation row : rows) {
            requireReadableRecord(row);
            long memberId = row.memberId();
            ShareExclusion exclusion = exclusions.get(memberId);
            AmountConfirmation now = new AmountConfirmation(gathering.draftRevision(), gathering.timeSlotId(),
                    amounts.get(memberId), units.get(memberId), exclusion);
            if (!ConfirmationPolicy.isConfirmed(row.latest(), now, row.reconfirmFrom())) {
                missing.add(memberId);
                continue;
            }
            // 지금 동의가 필요한 사람만 동의 기록을 붙인다. 예전에 해 둔 동의가 남아 있어도 필요 없으면 비운다
            payers.add(new Payer(memberId, units.get(memberId), amounts.get(memberId),
                    memberId == gathering.hostMemberId(), row.confirmationId(),
                    exclusion == null ? null : row.consentId()));
        }
        missing.sort(null);
        payers.sort((a, b) -> Long.compare(a.memberId(), b.memberId()));
        return new Checked(missing, missing.isEmpty() ? payers : List.of());
    }

    private static void requireValidCart(long gatheringId, Map<Long, Integer> quantities, List<MenuRow> menus, long storeId) {
        boolean valid = menus.size() == quantities.size();
        for (MenuRow menu : menus) {
            Integer quantity = quantities.get(menu.id());
            valid = valid && quantity != null && quantity > 0 && menu.storeId() == storeId && menu.price() >= 0;
        }
        if (!valid) {
            throw new IllegalStateException("장바구니에 잘못된 메뉴가 있습니다. gatheringId=" + gatheringId);
        }
    }

    // 기록과 번호는 함께 있거나 함께 없어야 한다. 번호가 어긋난 채로는 무엇을 확인했는지 남길 수 없다
    private void requireReadableRecord(MemberConfirmation row) {
        AmountConfirmation latest = row.latest();
        boolean agreed = latest != null && latest.agreedExclusion() != null;
        if ((latest != null) != (row.confirmationId() != null) || agreed != (row.consentId() != null)
                || row.reconfirmFrom() < 1 || row.reconfirmFrom() > gathering.draftRevision()) {
            throw new IllegalStateException("금액 확인 기록이 올바르지 않습니다. gatheringId=" + gathering.id());
        }
    }

    private static int sum(Map<Long, Integer> countByMember) {
        int sum = 0;
        for (int count : countByMember.values()) {
            sum = Math.addExact(sum, count);
        }
        return sum;
    }

    // 접수할 때의 이름과 단가. 나중에 메뉴가 바뀌어도 주문서에는 이 값이 남는다
    record Item(long menuId, String menuName, long unitPrice, int quantity, long lineAmount) {
    }

    // confirmationId와 consentId는 반드시 이 회원 본인의 기록이다
    record Payer(long memberId, int shareUnits, long amount, boolean host, long confirmationId, Long consentId) {
    }

    // missingMemberIds가 비어 있을 때만 payers에 전원이 들어 있다
    record Checked(List<Long> missingMemberIds, List<Payer> payers) {

        Checked {
            missingMemberIds = List.copyOf(missingMemberIds);
            payers = List.copyOf(payers);
        }
    }
}

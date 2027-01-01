package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.dto.CartItemQuantityResponse;
import com.moion.gathering.dto.CartItemRemovalResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.CartRepository.MenuRow;
import com.moion.gathering.repository.GatheringDetailQueryRepository;
import com.moion.gathering.repository.GatheringDetailQueryRepository.AccessibleGathering;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.member.supprot.MutableClock;
import com.moion.timeslot.config.StoreProperties;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

// DB 없이 잠금과 판정의 순서, 쓰지 않아야 할 때 쓰지 않는지를 본다
class CartItemServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDate.of(2026, 12, 20).atTime(16, 0);
    private static final long STORE = 900001;
    private static final long SLOT = 5;
    private static final long GATHERING = 10;
    private static final long HOST = 1;
    private static final long ME = 43;
    private static final long MENU = 8;

    private final MemberRepository members = mock(MemberRepository.class);
    private final GatheringDetailQueryRepository details = mock(GatheringDetailQueryRepository.class);
    private final GatheringRepository gatherings = mock(GatheringRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final CartRepository carts = mock(CartRepository.class);
    private final StoreProperties store = new StoreProperties(STORE);
    private final MutableClock clock = new MutableClock(NOW.atZone(SEOUL).toInstant(), SEOUL);
    private final CartItemService service = new CartItemService(
            new EditingGatheringGuard(members, details, gatherings, participations, store),
            carts, participations, gatherings, store, clock);

    @BeforeEach
    void editableGathering() {
        when(members.existsByIdAndStatus(ME, MemberStatus.ACTIVE)).thenReturn(true);
        when(details.findAccessible(ME, GATHERING, STORE)).thenReturn(accessible());
        locked("EDITING", 7);
        when(participations.lockActiveMember(ME)).thenReturn(true);
        when(participations.findCurrentMembers(GATHERING)).thenReturn(List.of(joined(1, HOST), joined(2, ME)));
        when(carts.findQuantities(GATHERING)).thenReturn(Map.of(MENU, 5));
        when(carts.lockMenus(anyCollection())).thenReturn(List.of(
                new MenuRow(MENU, STORE, "고기", 20_000, "ON_SALE", true, false)));
    }

    @Test
    @DisplayName("모임, 회원, 메뉴 순서로 잠근 뒤 저장하고, 금액이 바뀐 사람의 기준과 버전을 마지막에 올린다")
    void locksThenSaves() {
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(100_000L, 120_000L);

        CartItemQuantityResponse response = service.changeQuantity(ME, GATHERING, MENU, 6, 7);

        assertThat(response).isEqualTo(new CartItemQuantityResponse(GATHERING, MENU, 6, 20_000, 120_000, 8));
        InOrder order = inOrder(details, gatherings, participations, carts);
        order.verify(details).findAccessible(ME, GATHERING, STORE);
        order.verify(gatherings).lockById(GATHERING);
        order.verify(participations).lockActiveMember(ME);
        order.verify(details).findAccessible(ME, GATHERING, STORE);
        order.verify(participations).findCurrentMembers(GATHERING);
        order.verify(carts).lockMenus(new TreeSet<>(List.of(MENU)));
        order.verify(carts).currentTotal(GATHERING, STORE);
        order.verify(carts).updateQuantity(GATHERING, MENU, 6, ME, NOW);
        order.verify(carts).currentTotal(GATHERING, STORE);
        order.verify(participations).requireReconfirm(GATHERING, List.of(HOST, ME), 8);
        order.verify(gatherings).updateDraftRevision(GATHERING, 7, 8);
    }

    @Test
    @DisplayName("이미 그 수량이면 현재 단가와 합계, 버전을 답하고 아무것도 쓰지 않는다")
    void writesNothingForSameQuantity() {
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(100_000L);

        assertThat(service.changeQuantity(ME, GATHERING, MENU, 5, 7))
                .isEqualTo(new CartItemQuantityResponse(GATHERING, MENU, 5, 20_000, 100_000, 7));

        verifyNothingWritten();
    }

    @Test
    @DisplayName("0원 메뉴를 담아 금액이 그대로면 버전만 올리고 재확인은 요구하지 않는다")
    void raisesOnlyRevisionWhenAmountsStay() {
        when(carts.findQuantities(GATHERING)).thenReturn(Map.of());
        when(carts.lockMenus(anyCollection())).thenReturn(List.of(
                new MenuRow(MENU, STORE, "고기", 0, "ON_SALE", true, false)));

        assertThat(service.changeQuantity(ME, GATHERING, MENU, 1, 7).draftRevision()).isEqualTo(8);

        verify(carts).insertItem(GATHERING, MENU, 1, ME, NOW);
        verify(participations, never()).requireReconfirm(anyLong(), anyList(), anyInt());
        verify(gatherings).updateDraftRevision(GATHERING, 7, 8);
    }

    @Test
    @DisplayName("무관한 계정은 모임을 잠그지 못하고, 편집 종료는 버전보다 먼저, 버전은 메뉴보다 먼저 답한다")
    void answersInFixedOrder() {
        when(details.findAccessible(ME, GATHERING, STORE)).thenReturn(Optional.empty());
        assertRejected(ErrorCode.GATHERING_NOT_FOUND);
        verify(gatherings, never()).lockById(anyLong());

        when(details.findAccessible(ME, GATHERING, STORE)).thenReturn(accessible());
        locked("EDIT_LOCKED", 8);
        assertRejected(ErrorCode.GATHERING_NOT_EDITABLE);
        locked("EDITING", 8);
        assertRejected(ErrorCode.DRAFT_REVISION_MISMATCH);

        verifyNoInteractions(carts);
    }

    @Test
    @DisplayName("잠금을 기다린 뒤 참여가 끊겼으면 404, 탈퇴했으면 401이고 장바구니를 읽지 않는다")
    void checksAgainAfterLock() {
        when(details.findAccessible(ME, GATHERING, STORE)).thenReturn(accessible(), Optional.empty());
        assertRejected(ErrorCode.GATHERING_NOT_FOUND);

        when(details.findAccessible(ME, GATHERING, STORE)).thenReturn(accessible());
        when(participations.lockActiveMember(ME)).thenReturn(false);
        assertRejected(ErrorCode.AUTH_REQUIRED);

        verifyNoInteractions(carts);
    }

    @Test
    @DisplayName("참여 명단이 잘못됐거나 저장한 합계가 계산과 다르면 버전을 올리지 않고 멈춘다")
    void stopsOnBrokenData() {
        when(participations.findCurrentMembers(GATHERING)).thenReturn(List.of(joined(2, ME)));
        assertStops();
        when(participations.findCurrentMembers(GATHERING)).thenReturn(
                List.of(joined(1, HOST), joined(2, ME), joined(3, ME)));
        assertStops();
        when(participations.findCurrentMembers(GATHERING)).thenReturn(
                List.of(joined(1, HOST), new CurrentMember(2, ME, SLOT, SLOT, 1, 2)));
        assertStops();

        when(participations.findCurrentMembers(GATHERING)).thenReturn(List.of(joined(1, HOST), joined(2, ME)));
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(100_000L, 119_999L);
        assertStops();

        verify(gatherings, never()).updateDraftRevision(anyLong(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("뺄 때도 메뉴를 잠근 뒤 지우고, 판매가 중지된 메뉴도 막지 않으며, 기준과 버전을 마지막에 올린다")
    void locksThenDeletes() {
        when(carts.lockMenus(anyCollection())).thenReturn(List.of(
                new MenuRow(MENU, STORE, "고기", 20_000, "SOLD_OUT", false, false)));
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(110_000L, 10_000L);

        CartItemRemovalResponse response = service.removeItem(ME, GATHERING, MENU, 7);

        assertThat(response).isEqualTo(new CartItemRemovalResponse(GATHERING, MENU, 10_000, 8));
        InOrder order = inOrder(gatherings, participations, carts);
        order.verify(gatherings).lockById(GATHERING);
        order.verify(participations).lockActiveMember(ME);
        order.verify(carts).lockMenus(new TreeSet<>(List.of(MENU)));
        order.verify(carts).currentTotal(GATHERING, STORE);
        order.verify(carts).deleteItem(GATHERING, MENU);
        order.verify(carts).currentTotal(GATHERING, STORE);
        order.verify(participations).requireReconfirm(GATHERING, List.of(HOST, ME), 8);
        order.verify(gatherings).updateDraftRevision(GATHERING, 7, 8);
    }

    @Test
    @DisplayName("담겨 있지 않은 메뉴를 빼면 지금 합계와 버전을 답하고 쓰지 않는다. 그 번호의 메뉴를 찾아보지도 않는다")
    void writesNothingForMissingItem() {
        long notInCart = MENU + 1;
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(100_000L);
        assertThat(service.removeItem(ME, GATHERING, notInCart, 7))
                .isEqualTo(new CartItemRemovalResponse(GATHERING, notInCart, 100_000, 7));
        verify(carts).lockMenus(new TreeSet<>(List.of(MENU)));

        when(carts.findQuantities(GATHERING)).thenReturn(Map.of());
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(0L);
        assertThat(service.removeItem(ME, GATHERING, MENU, 7))
                .isEqualTo(new CartItemRemovalResponse(GATHERING, MENU, 0, 7));
        verify(carts, never()).lockMenus(new TreeSet<>());

        verifyNothingWritten();
    }

    @Test
    @DisplayName("지운 뒤 남은 합계가 계산과 다르면 버전을 올리지 않고 멈춘다")
    void stopsWhenRemainingTotalDiffers() {
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(110_000L, 9_999L);

        assertThatThrownBy(() -> service.removeItem(ME, GATHERING, MENU, 7))
                .isInstanceOf(IllegalStateException.class);

        verify(gatherings, never()).updateDraftRevision(anyLong(), anyInt(), anyInt());
    }

    private void assertRejected(ErrorCode code) {
        assertThatThrownBy(() -> service.changeQuantity(ME, GATHERING, MENU, 6, 7))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private void assertStops() {
        assertThatThrownBy(() -> service.changeQuantity(ME, GATHERING, MENU, 6, 7))
                .isInstanceOf(IllegalStateException.class);
    }

    private void verifyNothingWritten() {
        verify(carts, never()).insertItem(anyLong(), anyLong(), anyInt(), anyLong(), any());
        verify(carts, never()).updateQuantity(anyLong(), anyLong(), anyInt(), anyLong(), any());
        verify(carts, never()).deleteItem(anyLong(), anyLong());
        verify(participations, never()).requireReconfirm(anyLong(), anyList(), anyInt());
        verify(gatherings, never()).updateDraftRevision(anyLong(), anyInt(), anyInt());
    }

    private void locked(String status, int draftRevision) {
        when(gatherings.lockById(GATHERING)).thenReturn(Optional.of(
                new LockedGathering(GATHERING, HOST, SLOT, status, draftRevision, 1, null)));
    }

    private static Optional<AccessibleGathering> accessible() {
        return Optional.of(new AccessibleGathering(GATHERING, HOST, "EDITING", 7, SLOT, NOW,
                NOW.plusHours(3), LocalTime.of(11, 0), LocalTime.of(23, 0)));
    }

    private static CurrentMember joined(long participantId, long memberId) {
        return new CurrentMember(participantId, memberId, SLOT, SLOT, 1, 1);
    }
}

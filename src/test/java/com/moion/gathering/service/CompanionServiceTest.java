package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.domain.CompanionComposition;
import com.moion.gathering.dto.CompanionRequest;
import com.moion.gathering.dto.CompanionResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.JoinSlot;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.service.EditingGatheringGuard.EditingGathering;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.timeslot.config.StoreProperties;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

// DB 없이 저장 순서와, 쓰지 않아야 할 때 쓰지 않는지를 본다. 예약자 1명과 1몫 동반인 1명을 데려온 본인이 있는 모임이다
class CompanionServiceTest {

    private static final long STORE = 900001;
    private static final long SLOT = 5;
    private static final long GATHERING = 10;
    private static final long HOST = 1;
    private static final long ME = 43;
    // 회원 번호와 일부러 다르게 둔다. 동반인은 참여 번호로 저장해야 한다
    private static final long MY_PARTICIPATION = 77;

    private final EditingGatheringGuard guard = mock(EditingGatheringGuard.class);
    private final GatheringRepository gatherings = mock(GatheringRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final CartRepository carts = mock(CartRepository.class);
    private final CompanionService service = new CompanionService(
            guard, gatherings, participations, carts, new StoreProperties(STORE));

    @BeforeEach
    void editableGathering() {
        when(guard.lock(ME, GATHERING, 7)).thenReturn(new EditingGathering(
                new LockedGathering(GATHERING, HOST, SLOT, "EDITING", 7, 1, null), MY_PARTICIPATION,
                Map.of(HOST, 1, ME, 2), Map.of(HOST, 1, ME, 2)));
        when(gatherings.findJoinSlot(STORE, SLOT)).thenReturn(Optional.of(new JoinSlot(
                LocalDate.of(2026, 12, 20).atTime(19, 0), LocalTime.of(11, 0), LocalTime.of(23, 0), 4)));
        when(carts.lockAndReadCurrentTotal(GATHERING, STORE)).thenReturn(60_000L);
    }

    @Test
    @DisplayName("모임을 잠그고 메뉴 단가를 잡은 뒤 동반인, 재확인 기준, 버전 순서로 저장한다. 동반인은 참여 번호로 넣는다")
    void savesInOrder() {
        CompanionResponse response = service.replaceMine(ME, GATHERING, request(2, 1));

        assertThat(response).isEqualTo(new CompanionResponse(GATHERING, ME, 2, 2, 4, 8));
        InOrder order = inOrder(guard, carts, participations, gatherings);
        order.verify(guard).lock(ME, GATHERING, 7);
        order.verify(carts).lockAndReadCurrentTotal(GATHERING, STORE);
        order.verify(participations).replaceCompanions(MY_PARTICIPATION, 1, 2, 1);
        // 총액과 본인 몫은 그대로지만 예약자는 15,000원 대신 20,000원을 내게 돼 새로 동의해야 한다
        order.verify(participations).requireReconfirm(GATHERING, List.of(HOST), 8);
        order.verify(gatherings).updateDraftRevision(GATHERING, 7, 8);
    }

    @Test
    @DisplayName("빈 장바구니에서 0몫을 더하면 다시 확인할 사람이 없어 버전만 올린다")
    void raisesOnlyRevisionWhenNothingToConfirm() {
        when(carts.lockAndReadCurrentTotal(GATHERING, STORE)).thenReturn(0L);

        assertThat(service.replaceMine(ME, GATHERING, request(2, 1)).draftRevision()).isEqualTo(8);

        verify(participations, never()).requireReconfirm(anyLong(), anyList(), anyInt());
        verify(gatherings).updateDraftRevision(GATHERING, 7, 8);
    }

    @Test
    @DisplayName("지금과 같은 구성이면 지금 값을 답하고, 잘못된 몫이나 넘는 인원이면 거부한다. 어느 쪽도 메뉴를 잡거나 쓰지 않는다")
    void writesNothingWhenSameOrRejected() {
        assertThat(service.replaceMine(ME, GATHERING, request(1, 1)))
                .isEqualTo(new CompanionResponse(GATHERING, ME, 1, 2, 3, 7));

        // 인원까지 넘었어도 잘못된 몫을 먼저 알려 준다
        assertRejected(new CompanionRequest(7, new CompanionComposition(9, 1), false), ErrorCode.INVALID_SHARE_UNITS);
        assertRejected(request(3, 3), ErrorCode.PARTY_SIZE_OUT_OF_RANGE);

        verifyNoInteractions(carts, participations);
        verify(gatherings, never()).updateDraftRevision(anyLong(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("모임의 회차를 이 매장에서 찾지 못하면 저장하지 않고 멈춘다")
    void stopsWhenSlotIsMissing() {
        when(gatherings.findJoinSlot(STORE, SLOT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.replaceMine(ME, GATHERING, request(2, 1)))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(carts, participations);
    }

    private static CompanionRequest request(int count, int oneCount) {
        return new CompanionRequest(7, new CompanionComposition(count, oneCount), true);
    }

    private void assertRejected(CompanionRequest request, ErrorCode code) {
        assertThatThrownBy(() -> service.replaceMine(ME, GATHERING, request))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}

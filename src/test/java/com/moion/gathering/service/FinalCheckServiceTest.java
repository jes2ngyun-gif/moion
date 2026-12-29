package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.dto.FinalCheckResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.ConfirmationRepository;
import com.moion.gathering.repository.ConfirmationRepository.MemberConfirmation;
import com.moion.gathering.repository.GatheringDetailQueryRepository;
import com.moion.gathering.repository.GatheringDetailQueryRepository.AccessibleGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// DB 없이 거부 순서와, 예약자와 일반 참여자에게 주는 값의 차이를 본다
class FinalCheckServiceTest {

    private static final long STORE = 900001;
    private static final long HOST = 42;
    private static final long GUEST = 43;
    private static final long GATHERING = 10;
    private static final long SLOT = 5;
    private static final LocalDateTime JOINED = LocalDateTime.of(2026, 12, 20, 12, 0);

    private final MemberRepository members = mock(MemberRepository.class);
    private final GatheringDetailQueryRepository details = mock(GatheringDetailQueryRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final CartRepository carts = mock(CartRepository.class);
    private final ConfirmationRepository confirmations = mock(ConfirmationRepository.class);
    private final FinalCheckService service = new FinalCheckService(members, details, participations, carts,
            confirmations, new StoreProperties(STORE), Clock.system(ZoneId.of("Asia/Seoul")));

    @BeforeEach
    void prepare() {
        for (long me : new long[] {HOST, GUEST}) {
            when(members.existsByIdAndStatus(me, MemberStatus.ACTIVE)).thenReturn(true);
            when(details.findAccessible(me, GATHERING, STORE)).thenReturn(Optional.of(gathering("EDITING")));
        }
        when(participations.findCurrentMembers(GATHERING)).thenReturn(List.of(member(1, HOST), member(2, GUEST)));
        when(carts.currentTotal(GATHERING, STORE)).thenReturn(1L);
        when(confirmations.findLatest(GATHERING, 7, true)).thenReturn(List.of(row(HOST), row(GUEST)));
        when(confirmations.findLatest(GATHERING, 7, false)).thenReturn(List.of(row(HOST), row(GUEST)));
    }

    @Test
    @DisplayName("탈퇴한 회원은 401, 접근할 수 없는 모임은 404, 메뉴를 확정한 모임은 409이고 금액을 읽지 않는다")
    void rejectsBeforeReadingAmounts() {
        when(members.existsByIdAndStatus(HOST, MemberStatus.ACTIVE)).thenReturn(false);
        assertRejected(ErrorCode.AUTH_REQUIRED);
        verifyNoInteractions(details);

        when(members.existsByIdAndStatus(HOST, MemberStatus.ACTIVE)).thenReturn(true);
        when(details.findAccessible(HOST, GATHERING, STORE)).thenReturn(Optional.empty());
        assertRejected(ErrorCode.GATHERING_NOT_FOUND);

        when(details.findAccessible(HOST, GATHERING, STORE)).thenReturn(Optional.of(gathering("EDIT_LOCKED")));
        assertRejected(ErrorCode.GATHERING_NOT_EDITABLE);
        verifyNoInteractions(participations, carts, confirmations);
    }

    @Test
    @DisplayName("예약자는 명단과 금액이 모자란 회원을 받고, 일반 참여자는 둘 다 null이며 이름도 조회하지 않는다")
    void givesRosterOnlyToHost() {
        FinalCheckResponse host = service.getFinalCheck(HOST, GATHERING);
        assertThat(host.participants()).hasSize(2);
        assertThat(host.ineligibleMemberIds()).containsExactly(GUEST);

        FinalCheckResponse guest = service.getFinalCheck(GUEST, GATHERING);
        assertThat(guest.participants()).isNull();
        assertThat(guest.ineligibleMemberIds()).isNull();
        assertThat(guest.myAmount()).isZero();
        verify(confirmations).findLatest(GATHERING, 7, false);
    }

    @Test
    @DisplayName("확인 기록의 회원이 참여 명단과 다르면 일부만 보여 주지 않고 멈춘다")
    void stopsWhenRosterDiffers() {
        when(confirmations.findLatest(GATHERING, 7, true)).thenReturn(List.of(row(HOST)));

        assertThatThrownBy(() -> service.getFinalCheck(HOST, GATHERING))
                .isInstanceOf(IllegalStateException.class);
    }

    private void assertRejected(ErrorCode expected) {
        assertThatThrownBy(() -> service.getFinalCheck(HOST, GATHERING))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static AccessibleGathering gathering(String status) {
        return new AccessibleGathering(GATHERING, HOST, status, 7, SLOT, JOINED,
                LocalDateTime.of(2026, 12, 20, 19, 0), LocalTime.of(11, 0), LocalTime.of(23, 0));
    }

    private static CurrentMember member(long participantId, long memberId) {
        return new CurrentMember(participantId, memberId, SLOT, SLOT, 1, 1);
    }

    private static MemberConfirmation row(long memberId) {
        return new MemberConfirmation(memberId, null, JOINED, 1, null, null, null);
    }
}

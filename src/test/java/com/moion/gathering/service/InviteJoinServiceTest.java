package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.dto.InviteJoinResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.JoinSlot;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.gathering.repository.ParticipationRepository.PastParticipation;
import com.moion.global.api.BusinessException;
import com.moion.global.api.DuplicateSlotParticipationException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.member.supprot.MutableClock;
import com.moion.timeslot.config.StoreProperties;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;

// DB 없이 참여의 잠금·판정 순서와 롤백 뒤 충돌 처리를 본다
class InviteJoinServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final long STORE = 900001;
    private static final long SLOT = 5;
    private static final long GATHERING = 10;
    private static final long HOST = 1;
    private static final long ME = 43;
    private static final String TOKEN = "A".repeat(43);

    private final MemberRepository members = mock(MemberRepository.class);
    private final InviteLinkRepository inviteLinks = mock(InviteLinkRepository.class);
    private final GatheringRepository gatherings = mock(GatheringRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final CartRepository carts = mock(CartRepository.class);
    private final MutableClock clock = new MutableClock(DAY.atTime(16, 0).atZone(SEOUL).toInstant(), SEOUL);
    private final InviteJoinTx tx = new InviteJoinTx(members, inviteLinks, gatherings, participations, carts,
            new StoreProperties(STORE), clock);

    @BeforeEach
    void openInvite() {
        when(members.existsByIdAndStatus(ME, MemberStatus.ACTIVE)).thenReturn(true);
        when(inviteLinks.findGatheringId(TOKEN)).thenReturn(Optional.of(GATHERING));
        when(gatherings.lockById(GATHERING)).thenReturn(Optional.of(
                new LockedGathering(GATHERING, HOST, SLOT, "EDITING", 7, 1, null)));
        when(participations.lockActiveMember(ME)).thenReturn(true);
        when(gatherings.findJoinSlot(STORE, SLOT)).thenReturn(Optional.of(
                new JoinSlot(DAY.atTime(19, 0), LocalTime.of(11, 0), LocalTime.of(23, 0), 8)));
        when(inviteLinks.isLatestValid(GATHERING, TOKEN)).thenReturn(true);
        when(participations.findCurrentMembers(GATHERING)).thenReturn(List.of(joined(HOST)));
        when(participations.findActiveGatheringId(ME, SLOT)).thenReturn(Optional.empty());
        when(participations.findPast(GATHERING, ME)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("모임, 회원 순서로 잠근 뒤에 링크를 다시 확인하고, 메뉴 단가를 잡아 합계를 읽은 다음 참여와 버전을 저장한다")
    void locksBeforeChecking() {
        when(carts.lockAndReadCurrentTotal(GATHERING, STORE)).thenReturn(10_000L);

        JoinResult result = tx.joinOnce(ME, TOKEN);

        assertThat(result).isEqualTo(new JoinResult(true, new InviteJoinResponse(GATHERING, ME, "JOINED", 2, 8)));
        InOrder order = inOrder(gatherings, participations, inviteLinks, carts);
        order.verify(gatherings).lockById(GATHERING);
        order.verify(participations).lockActiveMember(ME);
        order.verify(inviteLinks).isLatestValid(GATHERING, TOKEN);
        order.verify(participations).findCurrentMembers(GATHERING);
        order.verify(carts).lockAndReadCurrentTotal(GATHERING, STORE);
        order.verify(participations).insertJoined(GATHERING, ME, SLOT, 8, DAY.atTime(16, 0));
        order.verify(participations).requireReconfirm(GATHERING, List.of(HOST), 8);
        order.verify(gatherings).updateDraftRevision(GATHERING, 7, 8);
    }

    @Test
    @DisplayName("활성 회원이 아니면 401이 먼저이고, 발급 형식이 아닌 토큰은 찾아보지 않고 404다")
    void rejectsBeforeLocking() {
        assertCode(ME, "A".repeat(42), ErrorCode.INVITE_UNAVAILABLE);
        when(members.existsByIdAndStatus(ME, MemberStatus.ACTIVE)).thenReturn(false);
        assertCode(ME, "A".repeat(42), ErrorCode.AUTH_REQUIRED);
        verifyNoInteractions(inviteLinks, gatherings);
    }

    @Test
    @DisplayName("여러 조건이 겹치면 무효 링크, 차단, 편집 종료, 마감 순서로 답한다")
    void answersFirstReason() {
        clock.set(DAY.atTime(17, 0).plusNanos(1_000).atZone(SEOUL).toInstant());
        when(gatherings.lockById(GATHERING)).thenReturn(Optional.of(
                new LockedGathering(GATHERING, HOST, SLOT, "EDIT_LOCKED", 7, 1, null)));
        when(participations.isBlocked(GATHERING, ME)).thenReturn(true);
        when(inviteLinks.isLatestValid(GATHERING, TOKEN)).thenReturn(false);

        assertCode(ME, TOKEN, ErrorCode.INVITE_UNAVAILABLE);
        when(inviteLinks.isLatestValid(GATHERING, TOKEN)).thenReturn(true);
        assertCode(ME, TOKEN, ErrorCode.PARTICIPATION_BLOCKED);
        when(participations.isBlocked(GATHERING, ME)).thenReturn(false);
        assertCode(ME, TOKEN, ErrorCode.GATHERING_NOT_EDITABLE);
        when(gatherings.lockById(GATHERING)).thenReturn(Optional.of(
                new LockedGathering(GATHERING, HOST, SLOT, "EDITING", 7, 1, null)));
        assertCode(ME, TOKEN, ErrorCode.REQUEST_WINDOW_CLOSED);
        verify(participations, never()).insertJoined(anyLong(), anyLong(), anyLong(), anyInt(), any());
        verifyNoInteractions(carts);
    }

    @Test
    @DisplayName("이미 참여 중이거나 정원이 찼거나 같은 회차의 다른 모임에 있으면 메뉴를 잡지 않는다")
    void doesNotLockMenusWithoutJoining() {
        when(participations.findCurrentMembers(GATHERING)).thenReturn(List.of(joined(HOST), joined(ME)));
        assertThat(tx.joinOnce(ME, TOKEN).created()).isFalse();

        when(participations.findCurrentMembers(GATHERING)).thenReturn(
                List.of(new CurrentMember(HOST, HOST, SLOT, SLOT, 8, 8)));
        assertCode(ME, TOKEN, ErrorCode.PARTY_SIZE_OUT_OF_RANGE);

        when(participations.findActiveGatheringId(ME, SLOT)).thenReturn(Optional.of(99L));
        assertThatThrownBy(() -> tx.joinOnce(ME, TOKEN)).isInstanceOf(DuplicateSlotParticipationException.class);
        verifyNoInteractions(carts);
    }

    @Test
    @DisplayName("이전 참여 시각과 같은 시각에 다시 참여하면 1마이크로초 뒤로 저장한다")
    void keepsRejoinTimeDistinct() {
        LocalDateTime before = DAY.atTime(16, 0);
        when(participations.findPast(GATHERING, ME)).thenReturn(Optional.of(new PastParticipation(77, before)));

        tx.joinOnce(ME, TOKEN);

        verify(participations).deleteCompanions(77);
        verify(participations).reactivate(77, SLOT, 8, before.plusNanos(1_000));
        verify(participations, never()).insertJoined(anyLong(), anyLong(), anyLong(), anyInt(), any());
        // 빈 장바구니라 금액이 바뀐 사람이 없다
        verify(participations, never()).requireReconfirm(anyLong(), any(), anyInt());
    }

    @Test
    @DisplayName("유일 키에서 막히면 롤백 뒤 다른 모임을 찾아 409로 알리고, 없으면 한 번만 다시 시도한다")
    void resolvesUniqueKeyConflict() {
        InviteJoinTx mockTx = mock(InviteJoinTx.class);
        InviteJoinService service = new InviteJoinService(mockTx, new ActiveSlotConflictDetector());
        JoinResult joined = new JoinResult(true, new InviteJoinResponse(GATHERING, ME, "JOINED", 2, 8));

        when(mockTx.joinOnce(ME, TOKEN)).thenThrow(duplicate("participant_u2"));
        when(mockTx.findOtherGathering(ME, TOKEN)).thenReturn(Optional.of(99L));
        assertThatThrownBy(() -> service.join(ME, TOKEN))
                .isInstanceOfSatisfying(DuplicateSlotParticipationException.class,
                        e -> assertThat(e.getConflictingGatheringId()).isEqualTo(99));

        InviteJoinTx retryTx = mock(InviteJoinTx.class);
        when(retryTx.findOtherGathering(ME, TOKEN)).thenReturn(Optional.empty());
        when(retryTx.joinOnce(ME, TOKEN)).thenThrow(duplicate("participant_u2")).thenReturn(joined);
        assertThat(new InviteJoinService(retryTx, new ActiveSlotConflictDetector()).join(ME, TOKEN))
                .isEqualTo(joined);

        InviteJoinTx brokenTx = mock(InviteJoinTx.class);
        when(brokenTx.findOtherGathering(ME, TOKEN)).thenReturn(Optional.empty());
        when(brokenTx.joinOnce(ME, TOKEN)).thenThrow(duplicate("participant_u2"));
        assertThatThrownBy(() -> new InviteJoinService(brokenTx, new ActiveSlotConflictDetector()).join(ME, TOKEN))
                .isInstanceOf(IllegalStateException.class);
        verify(brokenTx, times(2)).joinOnce(ME, TOKEN);
    }

    @Test
    @DisplayName("다른 유일 키 충돌과 잠금 시간 초과는 중복 참여로 바꾸지 않는다")
    void keepsOtherDatabaseErrors() {
        for (RuntimeException error : List.of(duplicate("participant_u1"),
                new CannotAcquireLockException("잠금 시간 초과", new SQLException("lock", "40001", 1205)))) {
            InviteJoinTx mockTx = mock(InviteJoinTx.class);
            when(mockTx.joinOnce(ME, TOKEN)).thenThrow(error);
            assertThatThrownBy(() -> new InviteJoinService(mockTx, new ActiveSlotConflictDetector()).join(ME, TOKEN))
                    .isSameAs(error);
            verify(mockTx, never()).findOtherGathering(anyLong(), any());
        }
    }

    private void assertCode(long memberId, String token, ErrorCode expected) {
        assertThatThrownBy(() -> tx.joinOnce(memberId, token))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static CurrentMember joined(long memberId) {
        return new CurrentMember(memberId + 100, memberId, SLOT, SLOT, 1, 1);
    }

    private static DuplicateKeyException duplicate(String key) {
        return new DuplicateKeyException("저장 실패", new SQLException(
                "Duplicate entry '43-5' for key 'participant." + key + "'", "23000", 1062));
    }
}

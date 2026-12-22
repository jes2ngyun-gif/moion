package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.config.InviteProperties;
import com.moion.gathering.dto.GatheringCreateResponse;
import com.moion.gathering.dto.InviteLinkResponse;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.SlotRow;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.global.api.BusinessException;
import com.moion.global.api.DuplicateSlotParticipationException;
import com.moion.global.api.ErrorCode;
import com.moion.member.supprot.MutableClock;
import com.moion.timeslot.config.StoreProperties;
import java.net.URI;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.env.MockEnvironment;

// DB 없이 모임 생성의 판정 순서와 마감 경계, 롤백 뒤 충돌 처리를 본다
class GatheringCreateServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final LocalTime OPEN = LocalTime.of(11, 0);
    private static final LocalTime CLOSE = LocalTime.of(23, 0);
    private static final long STORE = 900001;
    private static final long ME = 42;
    private static final long SLOT = 5;
    private static final long NEW_GATHERING = 10;
    private static final String TOKEN = "unit-test-token";

    private final GatheringRepository gatherings = mock(GatheringRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final InviteLinkRepository inviteLinks = mock(InviteLinkRepository.class);
    private final InviteTokenGenerator tokens = mock(InviteTokenGenerator.class);
    private final MutableClock clock = new MutableClock(DAY.atTime(16, 0).atZone(SEOUL).toInstant(), SEOUL);
    private final GatheringCreateTx tx = new GatheringCreateTx(gatherings, participations, inviteLinks, tokens,
            new InviteLinkUrlFactory(new InviteProperties(URI.create("https://moion.example")),
                    new MockEnvironment()),
            new StoreProperties(STORE), clock);

    @Test
    @DisplayName("당일 19시 회차는 개점 전 09:30과 마감 17:00 정각에 만들 수 있고 1마이크로초 뒤에는 422다")
    void allowsUntilDeadlineOfEveningSlot() {
        slotAt(DAY.atTime(19, 0));

        at(DAY.atTime(9, 30));
        assertThat(tx.createOnce(ME, SLOT).gatheringId()).isEqualTo(NEW_GATHERING);
        at(DAY.atTime(17, 0));
        assertThat(tx.createOnce(ME, SLOT).gatheringId()).isEqualTo(NEW_GATHERING);

        at(DAY.atTime(17, 0).plusNanos(1_000));
        assertClosed();
        verify(gatherings, times(2)).insertGathering(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("낮 12시 회차는 전날 22:00 정각까지 만들 수 있고 1마이크로초 뒤와 당일 09:30에는 422다")
    void usesPreviousNightDeadlineForNoonSlot() {
        slotAt(DAY.atTime(12, 0));

        at(DAY.minusDays(1).atTime(22, 0));
        assertThat(tx.createOnce(ME, SLOT).gatheringId()).isEqualTo(NEW_GATHERING);

        at(DAY.minusDays(1).atTime(22, 0).plusNanos(1_000));
        assertClosed();
        at(DAY.atTime(9, 30));
        assertClosed();
    }

    @Test
    @DisplayName("오늘부터 30일 뒤 회차는 만들 수 있고 31일 뒤 회차는 422다")
    void limitsBookingRange() {
        at(DAY.atTime(12, 0));

        slotAt(DAY.plusDays(30).atTime(19, 0));
        assertThat(tx.createOnce(ME, SLOT).gatheringId()).isEqualTo(NEW_GATHERING);

        slotAt(DAY.plusDays(31).atTime(19, 0));
        assertClosed();
    }

    @Test
    @DisplayName("모임·참여·링크를 같은 시각으로 순서대로 저장하고 저장 시각은 마이크로초로 자른다")
    void savesThreeRowsWithOneTimestamp() {
        slotAt(DAY.atTime(19, 0));
        // 16:59:59.999999900: 마감 전이다. 저장값은 .999999로 자른다
        at(DAY.atTime(16, 59, 59).plusNanos(999_999_900));
        LocalDateTime saved = DAY.atTime(16, 59, 59).plusNanos(999_999_000);

        GatheringCreateResponse response = tx.createOnce(ME, SLOT);

        assertThat(response).isEqualTo(new GatheringCreateResponse(NEW_GATHERING, ME, SLOT, "EDITING", 1,
                new InviteLinkResponse(1, "https://moion.example/i/" + TOKEN)));
        InOrder order = inOrder(participations, gatherings, inviteLinks);
        order.verify(participations).lockActiveMember(ME);
        order.verify(gatherings).findSlotForStore(STORE, SLOT);
        order.verify(participations).findActiveGatheringId(ME, SLOT);
        order.verify(gatherings).insertGathering(ME, SLOT, saved);
        order.verify(participations).insertJoined(NEW_GATHERING, ME, SLOT, saved);
        order.verify(inviteLinks).insertFirstLink(NEW_GATHERING, TOKEN, saved);
    }

    @Test
    @DisplayName("응답을 문자열로 바꿔도 공유 주소와 토큰이 나오지 않는다")
    void hidesTokenInToString() {
        slotAt(DAY.atTime(19, 0));

        GatheringCreateResponse response = tx.createOnce(ME, SLOT);

        assertThat(response.inviteLink().url()).endsWith("/i/" + TOKEN);
        assertThat(response.toString()).doesNotContain(TOKEN).doesNotContain("/i/");
        assertThat(response.inviteLink().toString()).doesNotContain(TOKEN).contains("version=1");
    }

    @Test
    @DisplayName("활성 회원이 아니면 회차를 읽지 않고 401이다")
    void rejectsInactiveMemberFirst() {
        when(participations.lockActiveMember(ME)).thenReturn(false);

        assertThatThrownBy(() -> tx.createOnce(ME, SLOT))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AUTH_REQUIRED));
        verifyNoInteractions(gatherings, inviteLinks, tokens);
    }

    @Test
    @DisplayName("설정 매장이 없으면 서버 오류, 그 매장에 회차가 없으면 404이고 아무것도 저장하지 않는다")
    void distinguishesMissingStoreAndSlot() {
        when(participations.lockActiveMember(ME)).thenReturn(true);
        when(gatherings.findSlotForStore(STORE, SLOT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tx.createOnce(ME, SLOT)).isInstanceOf(IllegalStateException.class);

        when(gatherings.findSlotForStore(STORE, SLOT))
                .thenReturn(Optional.of(new SlotRow(OPEN, CLOSE, null, null)));
        assertThatThrownBy(() -> tx.createOnce(ME, SLOT))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TIME_SLOT_NOT_FOUND));

        verify(participations, never()).findActiveGatheringId(anyLong(), anyLong());
        verify(gatherings, never()).insertGathering(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("영업시간 설정이 잘못된 매장은 서버 오류다")
    void failsOnInvalidHours() {
        when(participations.lockActiveMember(ME)).thenReturn(true);
        when(gatherings.findSlotForStore(STORE, SLOT)).thenReturn(Optional.of(
                new SlotRow(LocalTime.of(11, 0), LocalTime.of(11, 30), SLOT, DAY.atTime(19, 0))));

        assertThatThrownBy(() -> tx.createOnce(ME, SLOT)).isInstanceOf(IllegalStateException.class);
        verify(gatherings, never()).insertGathering(anyLong(), anyLong(), any());
    }

    @Test
    @DisplayName("같은 회차에 이미 참여 중이면 마감이 지났어도 422가 아니라 기존 모임 ID로 409다")
    void reportsExistingGatheringBeforeDeadlineCheck() {
        slotAt(DAY.atTime(19, 0));
        when(participations.findActiveGatheringId(ME, SLOT)).thenReturn(Optional.of(7L));
        at(DAY.atTime(18, 0));

        assertThatThrownBy(() -> tx.createOnce(ME, SLOT))
                .isInstanceOfSatisfying(DuplicateSlotParticipationException.class,
                        e -> assertThat(e.getConflictingGatheringId()).isEqualTo(7));
        verify(gatherings, never()).insertGathering(anyLong(), anyLong(), any());
        verifyNoInteractions(tokens, inviteLinks);
    }

    @Test
    @DisplayName("유일 키 participant_u2에서 막히면 롤백 뒤 다시 조회한 본인의 모임 ID로 409다")
    void resolvesWinnerAfterUniqueKeyConflict() {
        GatheringCreateTx mockTx = mock(GatheringCreateTx.class);
        GatheringCreateService service = new GatheringCreateService(mockTx, new ActiveSlotConflictDetector());
        when(mockTx.createOnce(ME, SLOT)).thenThrow(duplicate("participant.participant_u2"));
        when(mockTx.findConflict(ME, SLOT)).thenReturn(Optional.of(7L));

        assertThatThrownBy(() -> service.create(ME, SLOT))
                .isInstanceOfSatisfying(DuplicateSlotParticipationException.class,
                        e -> assertThat(e.getConflictingGatheringId()).isEqualTo(7));
        verify(mockTx, times(1)).createOnce(ME, SLOT);
    }

    @Test
    @DisplayName("먼저 저장한 쪽이 이미 나갔으면 한 번만 다시 시도하고, 그래도 확인되지 않으면 모임 ID를 추측하지 않는다")
    void retriesOnceWhenWinnerIsGone() {
        GatheringCreateTx mockTx = mock(GatheringCreateTx.class);
        GatheringCreateService service = new GatheringCreateService(mockTx, new ActiveSlotConflictDetector());
        GatheringCreateResponse created = new GatheringCreateResponse(NEW_GATHERING, ME, SLOT, "EDITING", 1,
                new InviteLinkResponse(1, "https://moion.example/i/" + TOKEN));
        when(mockTx.findConflict(ME, SLOT)).thenReturn(Optional.empty());

        when(mockTx.createOnce(ME, SLOT)).thenThrow(duplicate("participant.participant_u2")).thenReturn(created);
        assertThat(service.create(ME, SLOT)).isEqualTo(created);
        verify(mockTx, times(2)).createOnce(ME, SLOT);

        // 이미 예외를 던지게 해 둔 대역은 doThrow로 다시 정한다
        doThrow(duplicate("participant.participant_u2")).when(mockTx).createOnce(ME, SLOT);
        assertThatThrownBy(() -> service.create(ME, SLOT)).isInstanceOf(IllegalStateException.class);
        verify(mockTx, times(4)).createOnce(ME, SLOT);
    }

    @Test
    @DisplayName("다른 유일 키 충돌과 잠금 시간 초과는 중복 참여로 바꾸지 않고 그대로 올린다")
    void keepsOtherDatabaseFailures() {
        GatheringCreateTx mockTx = mock(GatheringCreateTx.class);
        GatheringCreateService service = new GatheringCreateService(mockTx, new ActiveSlotConflictDetector());

        when(mockTx.createOnce(ME, SLOT)).thenThrow(duplicate("participant.participant_u1"));
        assertThatThrownBy(() -> service.create(ME, SLOT)).isInstanceOf(DuplicateKeyException.class);

        doThrow(new CannotAcquireLockException("lock",
                new SQLException("Lock wait timeout exceeded", "40001", 1205))).when(mockTx).createOnce(ME, SLOT);
        assertThatThrownBy(() -> service.create(ME, SLOT)).isInstanceOf(CannotAcquireLockException.class);

        verify(mockTx, never()).findConflict(anyLong(), anyLong());
        verify(mockTx, times(2)).createOnce(ME, SLOT);
    }

    private void slotAt(LocalDateTime startsAt) {
        when(participations.lockActiveMember(ME)).thenReturn(true);
        when(gatherings.findSlotForStore(STORE, SLOT))
                .thenReturn(Optional.of(new SlotRow(OPEN, CLOSE, SLOT, startsAt)));
        when(participations.findActiveGatheringId(ME, SLOT)).thenReturn(Optional.empty());
        when(gatherings.insertGathering(anyLong(), anyLong(), any())).thenReturn(NEW_GATHERING);
        when(tokens.generate()).thenReturn(TOKEN);
    }

    private void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }

    private void assertClosed() {
        assertThatThrownBy(() -> tx.createOnce(ME, SLOT))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.REQUEST_WINDOW_CLOSED));
    }

    private DuplicateKeyException duplicate(String key) {
        return new DuplicateKeyException("insert failed",
                new SQLException("Duplicate entry '42-5' for key '" + key + "'", "23000", 1062));
    }
}

package com.moion.timeslot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moion.global.api.BusinessException;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.repository.TimeSlotQueryRepository;
import com.moion.timeslot.repository.TimeSlotQueryRepository.Slot;
import com.moion.timeslot.repository.TimeSlotQueryRepository.SlotRow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class TimeSlotQueryServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final long STORE = 900001;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final LocalTime OPEN = LocalTime.of(11, 0);
    private static final LocalTime CLOSE = LocalTime.of(23, 0);

    private final MemberRepository members = mock(MemberRepository.class);
    private final TimeSlotQueryRepository slots = mock(TimeSlotQueryRepository.class);

    @Test
    @DisplayName("활성 회원이 아니면 인증 오류로 끝내고 회차를 읽지 않는다")
    void stopsForInactiveMember() {
        when(members.existsByIdAndStatus(42L, MemberStatus.ACTIVE)).thenReturn(false);

        assertThatThrownBy(() -> service(fixed(16, 0)).getTimeSlots(42, DAY))
                .isInstanceOf(BusinessException.class).hasMessage("AUTH_REQUIRED");
        verify(slots, never()).findByStoreAndPeriod(anyLong(), any(), any());
    }

    @Test
    @DisplayName("기간 밖 날짜는 422 오류로 끝내고 회차를 읽지 않는다")
    void stopsForOutOfRangeDate() {
        active();
        var service = service(fixed(16, 0));

        assertThatThrownBy(() -> service.getTimeSlots(42, DAY.minusDays(1)))
                .isInstanceOf(BusinessException.class).hasMessage("DATE_OUT_OF_RANGE");
        assertThatThrownBy(() -> service.getTimeSlots(42, DAY.plusDays(31)))
                .isInstanceOf(BusinessException.class).hasMessage("DATE_OUT_OF_RANGE");
        verify(slots, never()).findByStoreAndPeriod(anyLong(), any(), any());
    }

    @Test
    @DisplayName("설정 매장 ID로 그날 00:00 이상 다음 날 00:00 미만을 한 번 조회하고 좌석을 계산한다")
    void readsOneDayAndComputesSeats() {
        active();
        when(slots.findByStoreAndPeriod(STORE, DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(row(5, 19, 20, 14), row(6, 20, 20, 20)));

        var result = service(fixed(16, 0)).getTimeSlots(42, DAY);

        assertThat(result.date()).isEqualTo(DAY);
        assertThat(result.items()).extracting(item -> item.timeSlotId()).containsExactly(5L, 6L);
        assertThat(result.items().get(0).remainingSeats()).isEqualTo(6);
        assertThat(result.items().get(1).remainingSeats()).isZero();
        // 만석이어도 시간 조건만 본다
        assertThat(result.items().get(1).requestableNow()).isTrue();
        assertThat(result.items().get(0).startsAt().toString()).isEqualTo("2026-12-20T19:00+09:00");
        assertThat(result.items().get(0).lastRequestAt().toString()).isEqualTo("2026-12-20T17:00+09:00");
        verify(slots).findByStoreAndPeriod(STORE, DAY.atStartOfDay(), DAY.plusDays(1).atStartOfDay());
    }

    @Test
    @DisplayName("한 요청 안에서는 처음 읽은 기준 시각 하나로 모든 회차를 판정한다")
    void usesOneNowPerRequest() {
        active();
        // 18시 회차의 마감은 16:00. 16:00에 한 번 읽고, 이후 시계를 다시 읽으면 1시간씩 흐른다
        var moving = new MovingClock(DAY.atTime(16, 0).atZone(SEOUL).toInstant());
        when(slots.findByStoreAndPeriod(anyLong(), any(), any()))
                .thenReturn(List.of(row(1, 18, 20, 0), row(2, 18, 20, 0), row(3, 18, 20, 0)));

        var result = service(moving).getTimeSlots(42, DAY);

        assertThat(result.items()).allMatch(item -> item.requestableNow());
    }

    @Test
    @DisplayName("매장은 있고 그날 회차가 없으면 빈 목록이다")
    void returnsEmptyListForStoreWithoutSlots() {
        active();
        when(slots.findByStoreAndPeriod(anyLong(), any(), any()))
                .thenReturn(List.of(new SlotRow(OPEN, CLOSE, 2, 8, null)));

        var result = service(fixed(16, 0)).getTimeSlots(42, DAY);

        assertThat(result.items()).isEmpty();
        assertThat(result.date()).isEqualTo(DAY);
    }

    @Test
    @DisplayName("설정 매장이 없으면 빈 목록이 아니라 서버 오류다")
    void failsWhenStoreIsMissing() {
        active();
        when(slots.findByStoreAndPeriod(anyLong(), any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service(fixed(16, 0)).getTimeSlots(42, DAY))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("storeId=900001");
    }

    @Test
    @DisplayName("회차가 없는 날에도 잘못된 영업시간은 서버 오류다")
    void failsOnInvalidHoursWithoutSlots() {
        active();
        when(slots.findByStoreAndPeriod(anyLong(), any(), any()))
                .thenReturn(List.of(new SlotRow(LocalTime.of(11, 0), LocalTime.of(11, 30), 2, 8, null)));

        assertThatThrownBy(() -> service(fixed(16, 0)).getTimeSlots(42, DAY))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("회차 조회 장애를 빈 목록으로 바꾸지 않고 그대로 전파한다")
    void propagatesQueryFailure() {
        active();
        when(slots.findByStoreAndPeriod(anyLong(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> service(fixed(16, 0)).getTimeSlots(42, DAY))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    @DisplayName("매장의 인원 범위를 그대로 내보낸다")
    void passesPartyRangeThrough() {
        active();
        Slot slot = new Slot(7, DAY.atTime(19, 0), DAY.atTime(20, 30), 12, 3);
        when(slots.findByStoreAndPeriod(anyLong(), any(), any()))
                .thenReturn(List.of(new SlotRow(OPEN, CLOSE, 4, 6, slot)));

        var item = service(fixed(16, 0)).getTimeSlots(42, DAY).items().get(0);

        assertThat(item.minParty()).isEqualTo(4);
        assertThat(item.maxParty()).isEqualTo(6);
        assertThat(item.capacity()).isEqualTo(12);
        assertThat(item.remainingSeats()).isEqualTo(9);
    }

    private void active() {
        when(members.existsByIdAndStatus(42L, MemberStatus.ACTIVE)).thenReturn(true);
    }

    private TimeSlotQueryService service(Clock clock) {
        return new TimeSlotQueryService(members, slots, new StoreProperties(STORE), clock);
    }

    private static Clock fixed(int hour, int minute) {
        return Clock.fixed(DAY.atTime(hour, minute).atZone(SEOUL).toInstant(), SEOUL);
    }

    private static SlotRow row(long id, int hour, int capacity, int secured) {
        LocalDateTime start = DAY.atTime(hour, 0);
        return new SlotRow(OPEN, CLOSE, 2, 8, new Slot(id, start, start.plusMinutes(90), capacity, secured));
    }

    // instant()를 부를 때마다 1시간씩 흐르는 시계. 기준 시각을 여러 번 읽으면 판정이 달라진다
    private static final class MovingClock extends Clock {

        private Instant next;

        MovingClock(Instant start) {
            this.next = start;
        }

        @Override
        public Instant instant() {
            Instant now = next;
            next = next.plus(Duration.ofHours(1));
            return now;
        }

        @Override
        public ZoneId getZone() {
            return SEOUL;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}

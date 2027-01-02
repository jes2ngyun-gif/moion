package com.moion.timeslot.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// 영업 11:00~23:00 매장 기준. 시각은 모두 서울 현지 시각이다.
class RequestWindowTest {

    private static final LocalTime OPEN = LocalTime.of(11, 0);
    private static final LocalTime CLOSE = LocalTime.of(23, 0);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 20);
    private static final LocalDate TOMORROW = TODAY.plusDays(1);

    @ParameterizedTest(name = "{0}시 회차의 최종 요청 가능 시각은 {1}")
    @CsvSource({
            "12, 2026-12-19T22:00",
            "13, 2026-12-20T11:00",
            "15, 2026-12-20T13:00",
            "18, 2026-12-20T16:00",
            "19, 2026-12-20T17:00",
            "21, 2026-12-20T19:00"
    })
    @DisplayName("시작 120분 전이 영업 전이면 전날 22시로 당기고, 아니면 시작 120분 전이다")
    void lastRequestAtByStartHour(int hour, LocalDateTime expected) {
        assertThat(window(TODAY.atTime(hour, 0)).lastRequestAt()).isEqualTo(expected);
    }

    @Test
    @DisplayName("7-4 당일 18시 회차는 16:00:00까지 요청할 수 있고 16:00:01부터 거부한다")
    void sixPmClosesAtFour() {
        RequestWindow window = window(TODAY.atTime(18, 0));
        assertThat(window.isRequestableAt(TODAY.atTime(16, 0))).isTrue();
        assertThat(window.isRequestableAt(TODAY.atTime(16, 0, 1))).isFalse();
    }

    @Test
    @DisplayName("7-5 다음 날 19시 회차는 오늘 22:00:00 허용, 22:00:01 거부, 다음 날 11:00 다시 허용")
    void nextEveningReopensNextMorning() {
        RequestWindow window = window(TOMORROW.atTime(19, 0));
        assertThat(window.lastRequestAt()).isEqualTo(TOMORROW.atTime(17, 0));
        assertThat(window.isRequestableAt(TODAY.atTime(22, 0))).isTrue();
        assertThat(window.isRequestableAt(TODAY.atTime(22, 0, 1))).isFalse();
        assertThat(window.isRequestableAt(TOMORROW.atTime(11, 0))).isTrue();
        // 오늘의 접수 종료(22시)는 최종 마감을 바꾸지 않는다
        assertThat(window.lastRequestAt()).isEqualTo(TOMORROW.atTime(17, 0));
    }

    @Test
    @DisplayName("7-6·7-9 다음 날 12시 회차의 최종 마감은 오늘 22시이고 회차 당일 09:30에도 거부한다")
    void noonSlotClosesPreviousNight() {
        RequestWindow window = window(TOMORROW.atTime(12, 0));
        assertThat(window.lastRequestAt()).isEqualTo(TODAY.atTime(22, 0));
        assertThat(window.isRequestableAt(TODAY.atTime(22, 0))).isTrue();
        assertThat(window.isRequestableAt(TODAY.atTime(22, 0, 1))).isFalse();
        assertThat(window.isRequestableAt(TOMORROW.atTime(9, 30))).isFalse();
    }

    @Test
    @DisplayName("마감 전이어도 개점 전에는 거부하고 11:00 정각부터 허용한다")
    void waitsForOpening() {
        RequestWindow window = window(TODAY.atTime(19, 0));
        assertThat(window.isRequestableAt(TODAY.atTime(9, 30))).isFalse();
        assertThat(window.isRequestableAt(TODAY.atTime(10, 59, 59))).isFalse();
        assertThat(window.isRequestableAt(TODAY.atTime(11, 0))).isTrue();
        assertThat(window.isRequestableAt(TODAY.atTime(17, 0))).isTrue();
        assertThat(window.isRequestableAt(TODAY.atTime(17, 0, 1))).isFalse();
    }

    @Test
    @DisplayName("13시 회차는 개점 정각과 마감이 같아 11:00:00만 허용하고 1마이크로초 뒤 거부한다")
    void openingEqualsDeadline() {
        RequestWindow window = window(TODAY.atTime(13, 0));
        assertThat(window.lastRequestAt()).isEqualTo(TODAY.atTime(11, 0));
        assertThat(window.isRequestableAt(TODAY.atTime(11, 0))).isTrue();
        assertThat(window.isRequestableAt(TODAY.atTime(11, 0, 0, 1_000))).isFalse();
    }

    @Test
    @DisplayName("이미 시작한 회차는 요청할 수 없다")
    void startedSlotIsClosed() {
        assertThat(window(TODAY.atTime(19, 0)).isRequestableAt(TODAY.atTime(19, 30))).isFalse();
    }

    @Test
    @DisplayName("7-8 예약 가능 기간은 오늘부터 30일 뒤까지 양 끝을 포함한다")
    void dateRangeIncludesBothEnds() {
        assertThat(RequestWindow.isDateInRange(TODAY.minusDays(1), TODAY)).isFalse();
        assertThat(RequestWindow.isDateInRange(TODAY, TODAY)).isTrue();
        assertThat(RequestWindow.isDateInRange(TODAY.plusDays(30), TODAY)).isTrue();
        assertThat(RequestWindow.isDateInRange(TODAY.plusDays(31), TODAY)).isFalse();
    }

    @Test
    @DisplayName("31일 뒤 회차는 영업시간 안이어도 요청할 수 없다")
    void outOfRangeSlotIsClosed() {
        RequestWindow window = window(TODAY.plusDays(31).atTime(19, 0));
        assertThat(window.isRequestableAt(TODAY.atTime(15, 0))).isFalse();
        assertThat(window(TODAY.plusDays(30).atTime(19, 0)).isRequestableAt(TODAY.atTime(15, 0))).isTrue();
    }

    @ParameterizedTest(name = "영업 {0}~{1}은 거부")
    @CsvSource({"23:00, 11:00", "11:00, 11:00", "11:00, 11:59"})
    @DisplayName("영업시간이 역전·동일·60분 미만이면 계산하지 않는다")
    void rejectsInvalidHours(LocalTime open, LocalTime close) {
        assertThatThrownBy(() -> RequestWindow.validateHours(open, close))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RequestWindow(TODAY.atTime(19, 0), open, close))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("영업시간이 정확히 60분이면 허용한다")
    void acceptsSixtyMinutes() {
        assertThatCode(() -> RequestWindow.validateHours(LocalTime.of(11, 0), LocalTime.of(12, 0)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("매장 응답 기한은 요청한 시각부터 60분이고 마이크로초까지 유지한다")
    void addsSixtyMinutesForResponse() {
        LocalDateTime requestedAt = TODAY.atTime(16, 0, 0, 123_456_000);
        assertThat(RequestWindow.responseDeadlineAt(requestedAt)).isEqualTo(TODAY.atTime(17, 0, 0, 123_456_000));
    }

    private static RequestWindow window(LocalDateTime startsAt) {
        return new RequestWindow(startsAt, OPEN, CLOSE);
    }
}

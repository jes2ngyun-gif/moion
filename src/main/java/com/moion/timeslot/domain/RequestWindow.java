package com.moion.timeslot.domain;

import org.springframework.cglib.core.Local;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

// 회차 하나의 매장 수락 요청 가능 시간. DB·HTTP·Clock 없이 서울 현지 시각만으로 계산한다.
// 전제: 매장은 자정을 넘기지 않고 매일 같은 시간에 영업하며, 회차는 그 영업시간 안에서 시작한다.
public final class RequestWindow {

    // 요청 마감: 회차 시작 120분 전
    static final Duration REQUEST_DEADLINE = Duration.ofMinutes(120);
    // 매장 응답 기한: 요청 시각부터 60분. 이 60분이 영업시간 안에 들어와야 한다
    static final Duration RESPONSE_WINDOW = Duration.ofMinutes(60);
    // 예약 가능 기간: 요청일 D부터 D+30일까지(양 끝 포함)
    static final int BOOKING_DAYS = 30;

    private final LocalDateTime startsAt;
    private final LocalTime openTime;
    private final LocalTime closeTime;

    public RequestWindow(LocalDateTime startsAt, LocalTime openTime, LocalTime closeTime) {
        validateHours(openTime, closeTime);
        this.startsAt = startsAt;
        this.openTime = openTime;
        this.closeTime = closeTime;
    }

    // 회차가 없는 날에도 매장 설정을 먼저 확인할 수 있게 따로 연다. 잘못된 설정은 서버 오류다
    public static void validateHours(LocalTime openTime, LocalTime closeTime) {
        if (openTime == null || closeTime == null || !openTime.isBefore(closeTime)
                || Duration.between(openTime, closeTime).compareTo(RESPONSE_WINDOW) < 0) {
            throw new IllegalStateException("매장 영업시간이 올바르지 않습니다. open=" + openTime + ", close=" + closeTime);
        }
    }

    // 오늘부터 30일 뒤까지 양 끝을 포함한다
    public static boolean isDateInRange(LocalDate date, LocalDate today) {
        return !date.isBefore(today) && !date.isAfter(today.plusDays(BOOKING_DAYS));
    }

    // 매장이 응답해야 하는 기한. 이 시각과 같거나 늦은 응답은 만료로 본다
    public static LocalDateTime responseDeadlineAt(LocalDateTime requestedAt) {
        return requestedAt.plus(RESPONSE_WINDOW);
    }

    // 회차별 최종 요청 가능 시각. 초대 참여 마감과 매장 수락 요청이 같은 값을 쓴다
    public LocalDateTime lastRequestAt() {
        LocalDate slotDate = startsAt.toLocalDate();
        LocalDateTime raw = startsAt.minus(REQUEST_DEADLINE);
        if (raw.isBefore(slotDate.atTime(openTime))) {
            // 예: 12시 회차의 10시는 영업 전이므로 전날 마지막 접수 시각(22시)으로 당긴다
            return lastAcceptance(slotDate.minusDays(1));
        }
        LocalDateTime limit = lastAcceptance(slotDate);
        return raw.isAfter(limit) ? limit : raw;
    }

    // 지금 새 요청을 받을 수 있는가. 오늘의 영업시간과 회차의 최종 마감을 모두 만족해야 한다
    public boolean isRequestableAt(LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        return isDateInRange(startsAt.toLocalDate(), today)
                && !now.isBefore(today.atTime(openTime))
                && !now.isAfter(lastAcceptance(today))
                && !now.isAfter(lastRequestAt());
    }

    // 그날 마지막으로 요청을 받을 수 있는 시각: 영업 종료 60분 전(정각 포함)
    private LocalDateTime lastAcceptance(LocalDate date) {
        return date.atTime(closeTime).minus(RESPONSE_WINDOW);
    }
}

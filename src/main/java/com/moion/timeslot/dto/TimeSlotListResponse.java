package com.moion.timeslot.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

// 하루치 회차 목록. 확보 좌석 수와 매장 내부 설정은 내보내지 않는다
public record TimeSlotListResponse(LocalDate date, List<Item> items) {

    public TimeSlotListResponse {
        items = List.copyOf(items);
    }

    // remainingSeats는 조회 시점의 남은 좌석, requestableNow는 좌석과 무관한 시간 조건만의 판정
    public record Item(long timeSlotId,
                       OffsetDateTime startsAt,
                       OffsetDateTime endsAt,
                       int capacity,
                       int remainingSeats,
                       int minParty,
                       int maxParty,
                       OffsetDateTime lastRequestAt,
                       boolean requestableNow) {
    }
}

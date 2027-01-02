package com.moion.gathering.dto;

import java.time.OffsetDateTime;

// 접수한 매장 수락 요청. 모두 주문서에 고정된 값이라 나중에 메뉴나 회차가 바뀌어도 그대로다
// requestStatus만 매장이 응답하면 바뀐다
public record StoreRequestResponse(long storeRequestId, long orderSheetId, int orderSheetVersion,
                                   String requestStatus, OffsetDateTime requestedAt, OffsetDateTime responseDeadline,
                                   TimeSlot timeSlot, int visitorCount, long totalAmount) {

    public record TimeSlot(long timeSlotId, OffsetDateTime startsAt, OffsetDateTime endsAt) {
    }
}

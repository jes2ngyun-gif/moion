package com.moion.global.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.validation.FieldError;

import java.time.OffsetDateTime;
import java.util.List;

// 오류 응답: {success, code, message, errors, timestamp}
// details는 추가로 알려 줄 내용이 있는 오류에만 있다. 그 밖의 오류에는 키 자체가 없다
public record ApiErrorResponse(boolean success, String code, String message, List<FieldErrorItem> errors,
                               OffsetDateTime timestamp,
                               @JsonInclude(JsonInclude.Include.NON_NULL) ErrorDetails details) {

    public static ApiErrorResponse of(ErrorCode errorCode, List<FieldErrorItem> errors, OffsetDateTime timestamp) {
        return new ApiErrorResponse(false, errorCode.name(), errorCode.getMessage(), errors, timestamp, null);
    }

    public static ApiErrorResponse slotConflict(ErrorCode errorCode, long conflictingGatheringId,
                                                OffsetDateTime timestamp) {
        return new ApiErrorResponse(false, errorCode.name(), errorCode.getMessage(), List.of(), timestamp,
                new SlotConflictDetails(conflictingGatheringId));
    }

    // 같은 코드라도 API마다 안내할 말이 다를 때 문구를 직접 정한다
    public static ApiErrorResponse withDetails(ErrorCode errorCode, String message, ErrorDetails details,
                                               OffsetDateTime timestamp) {
        return new ApiErrorResponse(false, errorCode.name(), message, List.of(), timestamp, details);
    }
}

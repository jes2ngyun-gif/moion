package com.moion.global.api;

import org.springframework.validation.FieldError;

import java.time.OffsetDateTime;
import java.util.List;

// 오류 응답: {success, code, message, errors, timestamp}
public record ApiErrorResponse(boolean success, String code, String message, List<FieldErrorItem> errors, OffsetDateTime timestamp) {

    public static ApiErrorResponse of(ErrorCode errorCode, List<FieldErrorItem> errors, OffsetDateTime timestamp) {
        return new ApiErrorResponse(false, errorCode.name(), errorCode.getMessage(), errors, timestamp);
    }
}

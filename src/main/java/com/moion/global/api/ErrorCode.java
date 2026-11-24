package com.moion.global.api;

import org.springframework.http.HttpStatus;

// 공통 계약과 API 상세에 정의한 오류 코드
public enum ErrorCode {

    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "보안 토큰이 없거나 올바르지 않습니다. 다시 시도해 주세요."),
    IDENTITY_VERIFICATION_INVALID(HttpStatus.CONFLICT, "본인인증을 다시 진행해 주세요."),
    MEMBER_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 가입된 회원입니다. 기존 계정으로 로그인해 주세요."),
    IDENTITY_PROVIDER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "본인인증 결과를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
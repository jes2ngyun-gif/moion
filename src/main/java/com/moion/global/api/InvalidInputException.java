package com.moion.global.api;

// 어노테이션으로 검사하기 어려운 입력 오류(예: 비밀번호 코드 포인트 수)용 예외
public class InvalidInputException extends RuntimeException {

    private final String field;
    private final String reason;

    public InvalidInputException(String field, String reason) {
        super(field + ": " + reason);
        this.field = field;
        this.reason = reason;
    }

    public String getField() {
        return field;
    }

    public String getReason() {
        return reason;
    }
}

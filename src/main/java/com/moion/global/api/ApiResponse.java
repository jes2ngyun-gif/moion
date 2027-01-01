package com.moion.global.api;

// 성공 응답 {success, code, message, data}
public record ApiResponse<T>(boolean success, String code, String message, T data) {

    public static <T> ApiResponse<T> ok(String message, T data) {
        return success("OK", message, data);
    }

    // 성공을 더 자세히 구분하는 API가 직접 코드를 정한다. 예: 새로 접수함, 이밎 접수함
    public static <T> ApiResponse<T> success(String code, String message, T data) {
        return new ApiResponse<>(true, code, message, data);
    }
}

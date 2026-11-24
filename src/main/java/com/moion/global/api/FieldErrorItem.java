package com.moion.global.api;

// 입력 오류 한 건: 어느 필드가 왜 잘못됐는지
public record FieldErrorItem(String field, String reason) {
}

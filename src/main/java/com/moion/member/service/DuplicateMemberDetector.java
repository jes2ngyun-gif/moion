package com.moion.member.service;

import org.hibernate.annotations.processing.SQL;
import org.springframework.stereotype.Component;

import java.sql.SQLException;

// 회원 INSERT 예외가 이메일(member_u1)·DI(member_u2) 중복인지 판정한다
// Spring 예외 타입이 아니라 MySQL 오류 번호 1062와 실제 제약 이름으로 판단한다
@Component
public class DuplicateMemberDetector {

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final String KEY_MARKER = "for key '";

    public boolean isDuplicateMember(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof SQLException sqlException
                    && sqlException.getErrorCode() == MYSQL_DUPLICATE_ENTRY) {
                String keyName = keyNameOf(sqlException.getMessage());
                return "member_u1".equals(keyName) || "member_u2".equals(keyName);
            }
            cause = cause.getCause();
        }
        return false;
    }

    // "Duplicate entry 'x' for key 'member.member_u2'" -> "member_u2"
    // MySQL 8은 키 이름 앞에 테이블 이름을 붙이므로 마지막 식별자만 비교한다
    String keyNameOf(String message) {
        if (message == null) {
            return null;
        }
        int start = message.lastIndexOf(KEY_MARKER);
        if (start < 0) {
            return null;
        }
        int end = message.indexOf('\'', start + KEY_MARKER.length());
        if (end < 0) {
            return null;
        }
        String key = message.substring(start + KEY_MARKER.length(), end);
        int dot = key.lastIndexOf('.');
        if (dot >= 0) {
            key = key.substring(dot + 1);
        }
        return key;
    }
}
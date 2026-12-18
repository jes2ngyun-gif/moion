package com.moion.gathering.service;

import org.springframework.stereotype.Component;

import java.sql.SQLException;

// 참여 저장 예외가 "같은 회원의 같은 회차 활성 참여 중복"(participant_u2)인지 판정한다
// MySQL 오류 번호 1062와 실제 제약 이름으로만 판단한다. 다른 유일 키나 다른 DB 오류는 중복으로 보지 않는다
@Component
public class ActiveSlotConflictDetector {

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final String KEY_MARKER = "for key '";
    private static final String ACTIVE_SLOT_KEY = "participant_u2";

    public boolean isActiveSlotConflict(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof SQLException sqlException
                    && sqlException.getErrorCode() == MYSQL_DUPLICATE_ENTRY) {
                return ACTIVE_SLOT_KEY.equals(keyNameOf(sqlException.getMessage()));
            }
            cause = cause.getCause();
        }
        return false;
    }

    // "Duplicate entry '42-5' for key 'participant.participant_u2'" -> "participant_u2"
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
        return dot >= 0 ? key.substring(dot + 1) : key;
    }
}

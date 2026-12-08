package com.moion.member.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

// 1062이면서 member_u1·member_u2일 때만 회원 중복인지 확인한다.
class DuplicateMemberDetectorTest {

    private final DuplicateMemberDetector detector = new DuplicateMemberDetector();

    @Test
    @DisplayName("1062이면서 키 이름이 member_u1·member_u2일 때만 회원 중복이다")
    void detectsOnlyMemberUniqueKeys() {
        assertThat(detector.isDuplicateMember(wrap(1062, "Duplicate entry 'a@b.c' for key 'member.member_u1'"))).isTrue();
        assertThat(detector.isDuplicateMember(wrap(1062, "Duplicate entry 'x' for key 'member_u2'"))).isTrue();
        assertThat(detector.isDuplicateMember(wrap(1062, "Duplicate entry '1' for key 'member.PRIMARY'"))).isFalse();
        assertThat(detector.isDuplicateMember(wrap(1062, "Duplicate entry 'x' for key 'other.member_u10'"))).isFalse();
        assertThat(detector.isDuplicateMember(wrap(1452, "Cannot add or update a child row"))).isFalse();
    }

    private DataIntegrityViolationException wrap(int errorCode, String message) {
        return new DataIntegrityViolationException("insert failed", new SQLException(message, "23000", errorCode));
    }
}
package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

// 1062이면서 정확히 participant_u2일 때만 같은 회차 중복 참여로 본다
class ActiveSlotConflictDetectorTest {

    private final ActiveSlotConflictDetector detector = new ActiveSlotConflictDetector();

    @Test
    @DisplayName("1062이면서 키 이름이 participant_u2일 때만 같은 회차 중복이다")
    void detectsOnlyActiveSlotKey() {
        assertThat(detector.isActiveSlotConflict(
                wrap(1062, "Duplicate entry '42-5' for key 'participant.participant_u2'"))).isTrue();
        assertThat(detector.isActiveSlotConflict(
                wrap(1062, "Duplicate entry '42-5' for key 'participant_u2'"))).isTrue();
        assertThat(detector.isActiveSlotConflict(
                wrap(1062, "Duplicate entry '10-42' for key 'participant.participant_u1'"))).isFalse();
        assertThat(detector.isActiveSlotConflict(
                wrap(1062, "Duplicate entry 'x' for key 'invite_link.invite_link_u1'"))).isFalse();
        assertThat(detector.isActiveSlotConflict(
                wrap(1062, "Duplicate entry 'x' for key 'other.participant_u20'"))).isFalse();
        assertThat(detector.isActiveSlotConflict(wrap(1452, "Cannot add or update a child row"))).isFalse();
        assertThat(detector.isActiveSlotConflict(wrap(1205, "Lock wait timeout exceeded"))).isFalse();
        assertThat(detector.isActiveSlotConflict(new IllegalStateException("participant_u2"))).isFalse();
    }

    private DataIntegrityViolationException wrap(int errorCode, String message) {
        return new DataIntegrityViolationException("insert failed", new SQLException(message, "23000", errorCode));
    }
}

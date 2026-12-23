package com.moion.gathering.repository;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// 참여 행과, 한 회원의 생성·참여 쓰기 순서를 정하는 회원 행 잠금
@Repository
public class ParticipationRepository {

    private final JdbcClient jdbc;

    public ParticipationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 활성 회원 행을 잠근다. 같은 회원의 생성·참여 쓰기는 여기서 한 줄로 선다
    // 탈퇴 등으로 활성 회원이 아니면 false
    public boolean lockActiveMember(long memberId) {
        return jdbc.sql("SELECT id FROM member WHERE id = :me AND status = 'ACTIVE' FOR UPDATE")
                .param("me", memberId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    // 본인이 그 회차에서 참여 중인 진행 모임. 내 정보 조회와 같은 조건이다
    // 편집으로 돌아온 모임도 포함하고, 종료돼 활성 회차가 풀린 모임은 제외한다
    public Optional<Long> findActiveGatheringId(long memberId, long slotId) {
        return jdbc.sql("""
                SELECT g.id
                FROM participant p JOIN gathering g ON g.id = p.gathering_id
                WHERE p.member_id = :me AND p.active_slot_id = :slotId
                  AND p.status = 'JOINED' AND p.left_at IS NULL
                  AND p.time_slot_id = g.time_slot_id AND p.active_slot_id = g.time_slot_id
                  AND g.status IN ('EDITING', 'EDIT_LOCKED') AND g.closed_at IS NULL
                """)
                .param("me", memberId)
                .param("slotId", slotId)
                .query(Long.class)
                .optional();
    }

    // active_slot_id에 회차 ID를 넣어야 유일 키(participant_u2)가 같은 회차 중복을 막는다. NULL이면 검사를 피한다
    public void insertJoined(long gatheringId, long memberId, long slotId, LocalDateTime joinedAt) {
        int inserted = jdbc.sql("""
                INSERT INTO participant
                    (gathering_id, member_id, time_slot_id, status, reconfirm_from_revision,
                     joined_at, left_at, active_slot_id)
                VALUES (:g, :me, :slotId, 'JOINED', 1, :t, NULL, :slotId)
                """)
                .param("g", gatheringId)
                .param("me", memberId)
                .param("slotId", slotId)
                .param("t", joinedAt)
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("참여를 저장하지 못했습니다.");
        }
    }

    // 현재 인원. 결제 예정자는 참여 계정 수, 방문자는 거기에 동반인 수를 더한 값. 0몫 동반인도 방문자다
    // 동반인을 붙이면 한 계정이 여러 줄이 되므로 계정은 DISTINCT로 센다
    public Headcount countCurrent(long gatheringId) {
        return jdbc.sql("""
                SELECT COUNT(DISTINCT p.id) AS payer_count,
                       COUNT(DISTINCT p.id) + COUNT(c.id) AS visitor_count
                FROM participant p
                LEFT JOIN companion c ON c.participant_id = p.id
                WHERE p.gathering_id = :g AND p.status = 'JOINED' AND p.left_at IS NULL
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new Headcount(rs.getInt("visitor_count"), rs.getInt("payer_count")))
                .single();
    }

    public record Headcount(int visitorCount, int payerCount) {
    }
}

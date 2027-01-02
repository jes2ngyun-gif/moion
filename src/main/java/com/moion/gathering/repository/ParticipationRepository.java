package com.moion.gathering.repository;

import java.time.LocalDateTime;
import java.util.List;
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

    // 활성 회원 행을 공유로 잡는다. 처리하는 동안 탈퇴하지 못하게 하지만, 같은 행을 읽기만 하는 요청은 막지 않는다
    // 매장 수락 요청은 참여자 전원에게 알림을 쓰고, 그때 DB가 받는 회원의 행도 공유로 잡는다
    // 두 예약자가 서로의 모임에도 참여 중일 때 여기서 FOR UPDATE를 쓰면 상대의 행을 기다리다 교착에 빠진다
    public boolean shareActiveMember(long memberId) {
        return jdbc.sql("SELECT id FROM member WHERE id = :me AND status = 'ACTIVE' FOR SHARE")
                .param("me", memberId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    // 회원 중 같은 회차의 다른 진행 모임에도 참여 중인 사람. 결과는 회원 번호 오름차순이다
    // 참여할 때 유일 키가 이미 막는다. active_slot_id가 잘못 비어 그 검사를 피한 행까지 찾으려고 모임의 회차로 비교한다
    public List<Long> findConflictingMemberIds(long gatheringId, long slotId, List<Long> memberIds) {
        return jdbc.sql("""
                SELECT DISTINCT p.member_id
                FROM participant p
                JOIN gathering other ON other.id = p.gathering_id
                WHERE p.member_id IN (:memberIds) AND p.gathering_id <> :g
                  AND p.status = 'JOINED' AND p.left_at IS NULL
                  AND other.time_slot_id = :slotId
                  AND other.status IN ('EDITING', 'EDIT_LOCKED') AND other.closed_at IS NULL
                ORDER BY p.member_id
                """)
                .param("memberIds", memberIds)
                .param("g", gatheringId)
                .param("slotId", slotId)
                .query(Long.class)
                .list();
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

    // 모임을 만든 예약자의 참여. 첫 분담안(주문 내용) 버전 1부터 확인하면 된다
    public void insertJoined(long gatheringId, long memberId, long slotId, LocalDateTime joinedAt) {
        insertJoined(gatheringId, memberId, slotId, 1, joinedAt);
    }

    // active_slot_id에 회차 ID를 넣어야 유일 키(participant_u2)가 같은 회차 중복을 막는다. NULL이면 검사를 피한다
    // reconfirmFrom은 이 분담안(주문 내용) 버전부터의 금액 확인만 유효하다는 기준이다
    public void insertJoined(long gatheringId, long memberId, long slotId, int reconfirmFrom,
                             LocalDateTime joinedAt) {
        int inserted = jdbc.sql("""
                INSERT INTO participant
                    (gathering_id, member_id, time_slot_id, status, reconfirm_from_revision,
                     joined_at, left_at, active_slot_id)
                VALUES (:g, :me, :slotId, 'JOINED', :reconfirmFrom, :t, NULL, :slotId)
                """)
                .param("g", gatheringId)
                .param("me", memberId)
                .param("slotId", slotId)
                .param("reconfirmFrom", reconfirmFrom)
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

    // 해제하지 않은 차단이 있는가
    public boolean isBlocked(long gatheringId, long memberId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM gathering_block
                WHERE gathering_id = :g AND member_id = :me AND unblocked_at IS NULL
                """)
                .param("g", gatheringId)
                .param("me", memberId)
                .query(Integer.class)
                .single() > 0;
    }

    // 현재 참여자를 한 계정당 한 줄로 읽는다. 몫은 본인 1 + 동반인 몫(0 또는 1)의 합이다
    public List<CurrentMember> findCurrentMembers(long gatheringId) {
        return jdbc.sql("""
                SELECT p.id, p.member_id, p.time_slot_id, p.active_slot_id,
                       1 + COUNT(c.id) AS visitor_count, 1 + COALESCE(SUM(c.share_units), 0) AS share_units
                FROM participant p
                LEFT JOIN companion c ON c.participant_id = p.id
                WHERE p.gathering_id = :g AND p.status = 'JOINED' AND p.left_at IS NULL
                GROUP BY p.id, p.member_id, p.time_slot_id, p.active_slot_id
                ORDER BY p.id
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new CurrentMember(
                        rs.getLong("id"),
                        rs.getLong("member_id"),
                        rs.getLong("time_slot_id"),
                        rs.getObject("active_slot_id", Long.class),
                        rs.getInt("visitor_count"),
                        rs.getInt("share_units")))
                .list();
    }

    // 이 모임에 남아 있는 본인의 예전 참여 행. 지금 참여 중이 아닌 것을 확인한 뒤에 쓴다
    public Optional<PastParticipation> findPast(long gatheringId, long memberId) {
        return jdbc.sql("SELECT id, joined_at FROM participant WHERE gathering_id = :g AND member_id = :me")
                .param("g", gatheringId)
                .param("me", memberId)
                .query((rs, rowNum) -> new PastParticipation(
                        rs.getLong("id"), rs.getObject("joined_at", LocalDateTime.class)))
                .optional();
    }

    public void deleteCompanions(long participantId) {
        jdbc.sql("DELETE FROM companion WHERE participant_id = :p")
                .param("p", participantId)
                .update();
    }

    // 이 참여자의 동반인을 모두 지우고 새 구성으로 넣는다. 1몫 oneCount명, 나머지는 0몫이다
    // 지운 수가 잠근 뒤 읽은 수와 다르면 그 사이 누군가 바꾼 것이므로 멈춘다
    public void replaceCompanions(long participantId, int expectedOldCount, int count, int oneCount) {
        int deleted = jdbc.sql("DELETE FROM companion WHERE participant_id = :p")
                .param("p", participantId)
                .update();
        if (deleted != expectedOldCount) {
            throw new IllegalStateException("동반인 수가 읽은 값과 다릅니다. participantId=" + participantId);
        }
        for (int i = 0; i < count; i++) {
            insertCompanion(participantId, i < oneCount ? 1 : 0);
        }
    }

    private void insertCompanion(long participantId, int shareUnits) {
        int inserted = jdbc.sql("INSERT INTO companion (participant_id, share_units) VALUES (:p, :units)")
                .param("p", participantId)
                .param("units", shareUnits)
                .update();
        if (inserted != 1) {
            throw new IllegalStateException("동반인을 저장하지 못했습니다. participantId=" + participantId);
        }
    }

    // 나갔거나 내보내진 참여 행을 다시 참여 중으로 바꾼다
    public void reactivate(long participantId, long slotId, int reconfirmFrom, LocalDateTime joinedAt) {
        int updated = jdbc.sql("""
                UPDATE participant
                SET status = 'JOINED', time_slot_id = :slotId, active_slot_id = :slotId,
                    left_at = NULL, joined_at = :t, reconfirm_from_revision = :reconfirmFrom
                WHERE id = :p AND status IN ('LEFT', 'KICKED') AND active_slot_id IS NULL
                """)
                .param("slotId", slotId)
                .param("t", joinedAt)
                .param("reconfirmFrom", reconfirmFrom)
                .param("p", participantId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("재참여를 저장하지 못했습니다. participantId=" + participantId);
        }
    }

    // 금액, 몫이나 동의할 내용이 바뀐 참여자는 새 분담안(주문 내용) 버전부터 다시 확인해야 한다
    public void requireReconfirm(long gatheringId, List<Long> memberIds, int reconfirmFrom) {
        int updated = jdbc.sql("""
                UPDATE participant SET reconfirm_from_revision = :reconfirmFrom
                WHERE gathering_id = :g AND member_id IN (:memberIds)
                  AND status = 'JOINED' AND left_at IS NULL
                """)
                .param("reconfirmFrom", reconfirmFrom)
                .param("g", gatheringId)
                .param("memberIds", memberIds)
                .update();
        if (updated != memberIds.size()) {
            throw new IllegalStateException("재확인 기준을 올리지 못했습니다. gatheringId=" + gatheringId);
        }
    }

    public record Headcount(int visitorCount, int payerCount) {
    }

    // visitorCount는 본인과 동반인 수, shareUnits는 이 계정이 낼 몫이다
    public record CurrentMember(long participantId, long memberId, long timeSlotId, Long activeSlotId,
                                int visitorCount, int shareUnits) {
    }

    public record PastParticipation(long id, LocalDateTime joinedAt) {
    }
}

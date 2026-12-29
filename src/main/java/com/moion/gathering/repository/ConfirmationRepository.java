package com.moion.gathering.repository;

import com.moion.gathering.domain.AmountConfirmation;
import com.moion.gathering.domain.ConfirmationPolicy;
import com.moion.gathering.domain.ShareExclusion;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

// 참여자의 금액 확인과 분담 제외 동의 기록
@Repository
public class ConfirmationRepository {

    private final JdbcClient jdbc;

    public ConfirmationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 현재 참여자 한 명당 한 줄. 재확인 기준부터 지금 버전까지의 확인 중 마지막 것을 붙인다
    // LEFT JOIN이라 아직 확인하지 않은 사람도 명단에 남는다. 동의는 그 확인과 같은 버전의 것만 붙인다
    // 이름은 명단을 볼 수 있는 예약자가 조회할 때만 읽는다
    public List<MemberConfirmation> findLatest(long gatheringId, int draftRevision, boolean withNames) {
        return jdbc.sql("""
                SELECT p.member_id, p.joined_at, p.reconfirm_from_revision,
                       IF(:withNames, m.name, NULL) AS display_name,
                       a.id AS confirmation_id, a.draft_revision, a.time_slot_id, a.amount, a.share_units,
                       e.id AS consent_id, e.before_amount, e.after_amount, e.reason
                FROM participant p
                JOIN member m ON m.id = p.member_id
                LEFT JOIN amount_confirmation a
                  ON a.gathering_id = p.gathering_id AND a.member_id = p.member_id
                 AND a.draft_revision = (
                     SELECT MAX(x.draft_revision) FROM amount_confirmation x
                     WHERE x.gathering_id = p.gathering_id AND x.member_id = p.member_id
                       AND x.draft_revision BETWEEN p.reconfirm_from_revision AND :draftRevision
                 )
                LEFT JOIN share_exclusion_consent e
                  ON e.gathering_id = a.gathering_id AND e.member_id = a.member_id
                 AND e.draft_revision = a.draft_revision
                WHERE p.gathering_id = :g AND p.status = 'JOINED' AND p.left_at IS NULL
                ORDER BY p.id
                """)
                .param("withNames", withNames)
                .param("draftRevision", draftRevision)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new MemberConfirmation(
                        rs.getLong("member_id"),
                        rs.getString("display_name"),
                        rs.getObject("joined_at", LocalDateTime.class),
                        rs.getInt("reconfirm_from_revision"),
                        toConfirmation(rs),
                        rs.getObject("confirmation_id", Long.class),
                        rs.getObject("consent_id", Long.class)))
                .list();
    }

    // 확인한 내용과 그때의 환불 기준을 함께 남긴다. 나중에 기준이 바뀌어도 이 사람이 본 기준을 알 수 있다
    public long insertConfirmation(long gatheringId, long memberId, AmountConfirmation confirmation,
                                   LocalDateTime now) {
        var keys = new GeneratedKeyHolder();
        int inserted = jdbc.sql("""
                INSERT INTO amount_confirmation
                    (gathering_id, member_id, draft_revision, time_slot_id, amount, share_units,
                     full_refund_minutes_before, cancel_penalty_rate, noshow_penalty_rate, confirmed_at)
                VALUES (:g, :me, :revision, :slot, :amount, :units, :freeMinutes, :cancelRate, :noShowRate, :now)
                """)
                .param("g", gatheringId)
                .param("me", memberId)
                .param("revision", confirmation.draftRevision())
                .param("slot", confirmation.timeSlotId())
                .param("amount", confirmation.amount())
                .param("units", confirmation.shareUnits())
                .param("freeMinutes", ConfirmationPolicy.FREE_CANCEL_MINUTES)
                .param("cancelRate", ConfirmationPolicy.LATE_CANCEL_PENALTY_PERCENT)
                .param("noShowRate", ConfirmationPolicy.NO_SHOW_PENALTY_PERCENT)
                .param("now", now)
                .update(keys);
        return savedId(inserted, keys, gatheringId);
    }

    // 금액 확인과 같은 버전, 같은 시각으로 남긴다
    public long insertConsent(long gatheringId, long memberId, int draftRevision, ShareExclusion exclusion,
                              LocalDateTime now) {
        var keys = new GeneratedKeyHolder();
        int inserted = jdbc.sql("""
                INSERT INTO share_exclusion_consent
                    (gathering_id, member_id, draft_revision, before_amount, after_amount, reason, consented_at)
                VALUES (:g, :me, :revision, :before, :after, :reason, :now)
                """)
                .param("g", gatheringId)
                .param("me", memberId)
                .param("revision", draftRevision)
                .param("before", exclusion.beforeAmount())
                .param("after", exclusion.afterAmount())
                .param("reason", exclusion.reason())
                .param("now", now)
                .update(keys);
        return savedId(inserted, keys, gatheringId);
    }

    private static long savedId(int inserted, GeneratedKeyHolder keys, long gatheringId) {
        Number id = keys.getKey();
        if (inserted != 1 || id == null) {
            throw new IllegalStateException("금액 확인을 저장하지 못했습니다. gatheringId=" + gatheringId);
        }
        return id.longValue();
    }

    // LEFT JOIN으로 붙을 줄이 없으면 id가 NULL이다. getLong은 NULL을 0으로 바꾸므로 getObject로 확인한다
    private static AmountConfirmation toConfirmation(ResultSet rs) throws SQLException {
        if (rs.getObject("confirmation_id") == null) {
            return null;
        }
        ShareExclusion agreed = rs.getObject("consent_id") == null ? null : new ShareExclusion(
                rs.getLong("before_amount"), rs.getLong("after_amount"), rs.getString("reason"));
        return new AmountConfirmation(rs.getInt("draft_revision"), rs.getLong("time_slot_id"),
                rs.getLong("amount"), rs.getInt("share_units"), agreed);
    }

    // latest와 confirmationId는 아직 확인하지 않았으면 null이고, consentId는 함께 한 동의가 없으면 null이다
    public record MemberConfirmation(long memberId, String name, LocalDateTime joinedAt, int reconfirmFrom,
                                     AmountConfirmation latest, Long confirmationId, Long consentId) {
    }
}

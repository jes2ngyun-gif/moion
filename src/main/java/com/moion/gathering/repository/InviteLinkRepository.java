package com.moion.gathering.repository;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;

// 초대 링크 행. 토큰은 현재 참여자가 다시 조회할 수 있게 원문으로 저장
@Repository
public class InviteLinkRepository {

    private final JdbcClient jdbc;

    public InviteLinkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 생성 열 active_gathering_id는 직접 쓰지 않는다. DB가 status로 계산한다
    public void insertFirstLink(long gatheringId, String token, LocalDateTime issuedAt) {
        int inserted;
        try {
            inserted = jdbc.sql("""
                    INSERT INTO invite_link
                        (gathering_id, version, token, status, issued_at, ended_at)
                    VALUES (:g, 1, :token, 'VALID', :t, NULL)
                    """)
                    .param("g", gatheringId)
                    .param("token", token)
                    .param("t", issuedAt)
                    .update();
        } catch (DataAccessException e) {
            // MySQL 오류 원문("Duplicate entry '토큰' ...")이 로그에 남지 않게 원인 예외를 넘기지 않는다
            throw new InviteLinkStorageException("insertFirstLink", errorCodeOf(e));
        }
        if (inserted != 1) {
            throw new InviteLinkStorageException("insertFirstLink", 0);
        }
    }

    // 가장 최근에 발급한 링크 한 개. 닫힌 링크도 읽는다(마지막 발급 버전은 링크가 닫힌 뒤에도 보여 준다)
    // 옛 버전으로 거슬러 올라가지 않으므로 교체되거나 닫힌 링크가 되살아나지 않는다
    public Optional<LatestLink> findLatest(long gatheringId) {
        return jdbc.sql("""
                SELECT version, token, (status = 'VALID' AND ended_at IS NULL) AS valid
                FROM invite_link
                WHERE gathering_id = :g
                ORDER BY version DESC
                LIMIT 1
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new LatestLink(
                        rs.getInt("version"), rs.getString("token"), rs.getBoolean("valid")))
                .optional();
    }

    // 이 회원이 토큰으로 열어 볼 수 있는 모임. 아직 참여하지 않은 회원도 본다
    // 토큰은 대소문자까지 같아야 한다(열의 이진 collation). 하나라도 어긋나면 이유를 구분하지 않고 비어 있다
    public Optional<OpenInvite> findOpenInvite(String token, long memberId, long storeId) {
        return jdbc.sql("""
                SELECT g.id, g.time_slot_id, ts.starts_at, s.open_time, s.close_time, s.max_party
                FROM invite_link l
                JOIN gathering g ON g.id = l.gathering_id
                JOIN time_slot ts ON ts.id = g.time_slot_id
                JOIN store s ON s.id = ts.store_id AND s.id = :storeId
                WHERE l.token = :token AND l.status = 'VALID' AND l.ended_at IS NULL
                  AND l.version = (SELECT MAX(latest.version) FROM invite_link latest
                                   WHERE latest.gathering_id = l.gathering_id)
                  AND g.status = 'EDITING' AND g.closed_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM gathering_block b
                                  WHERE b.gathering_id = g.id AND b.member_id = :me
                                    AND b.unblocked_at IS NULL)
                """)
                .param("token", token)
                .param("me", memberId)
                .param("storeId", storeId)
                .query((rs, rowNum) -> new OpenInvite(
                        rs.getLong("id"),
                        rs.getLong("time_slot_id"),
                        rs.getObject("starts_at", LocalDateTime.class),
                        rs.getObject("open_time", LocalTime.class),
                        rs.getObject("close_time", LocalTime.class),
                        rs.getInt("max_party")))
                .optional();
    }

    // 토큰이 가리키는 모임 번호만 찾는다. 링크가 유효한지는 모임을 잠근 뒤 isLatestValid로 본다
    public Optional<Long> findGatheringId(String token) {
        return jdbc.sql("SELECT gathering_id FROM invite_link WHERE token = :token")
                .param("token", token)
                .query(Long.class)
                .optional();
    }

    // 이 토큰이 그 모임에서 가장 최근에 발급한 링크이고 아직 유효한가
    public boolean isLatestValid(long gatheringId, String token) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM invite_link link
                WHERE link.gathering_id = :g AND link.token = :token
                  AND link.status = 'VALID' AND link.ended_at IS NULL
                  AND link.version = (SELECT MAX(latest.version) FROM invite_link latest
                                      WHERE latest.gathering_id = :g)
                """)
                .param("g", gatheringId)
                .param("token", token)
                .query(Integer.class)
                .single() == 1;
    }

    private static int errorCodeOf(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof SQLException sqlException) {
                return sqlException.getErrorCode();
            }
            cause = cause.getCause();
        }
        return 0;
    }

    public record OpenInvite(long gatheringId, long timeSlotId, LocalDateTime startsAt,
                             LocalTime openTime, LocalTime closeTime, int maxParty) {
    }

    // 토큰이 로그에 찍히지 않게 toString에서 뺀다
    public record LatestLink(int version, String token, boolean valid) {

        @Override
        public String toString() {
            return "LatestLink[version=" + version + ", valid=" + valid + "]";
        }
    }
}

package com.moion.gathering.repository;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.sql.SQLException;
import java.time.LocalDateTime;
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

    // 토큰이 로그에 찍히지 않게 toString에서 뺀다
    public record LatestLink(int version, String token, boolean valid) {

        @Override
        public String toString() {
            return "LatestLink[version=" + version + ", valid=" + valid + "]";
        }
    }
}

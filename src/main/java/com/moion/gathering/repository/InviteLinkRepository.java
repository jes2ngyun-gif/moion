package com.moion.gathering.repository;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.time.LocalDateTime;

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
}

package com.moion.member.repository;

import com.moion.member.dto.MyInfoResponse.ActiveGathering;
import com.moion.member.dto.MyInfoResponse.StaffStore;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// 회원 한 명과 두 목록을 분리해 읽는다. 모임 수와 매장 수를 곱한 만큼 행이 늘지 않는다.
@Repository
public class MyInfoQueryRepository {

    private final JdbcClient jdbc;

    public MyInfoQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 비밀번호 해시, DI 해시, 생년월일과 운영자 여부는 읽지 않는다.
    public Optional<Profile> findActiveProfile(long memberId) {
        return jdbc.sql("""
                SELECT id, email, name
                FROM member
                WHERE id = :memberId AND status = 'ACTIVE'
                """)
                .param("memberId", memberId)
                .query((rs, rowNum) -> new Profile(
                        rs.getLong("id"), rs.getString("email"), rs.getString("name")))
                .optional();
    }

    // 예약자도 participant에 한 행이 있다. 회차 변경 도중 불일치한 행은 내보내지 않는다.
    public List<ActiveGathering> findActiveGatherings(long memberId) {
        return jdbc.sql("""
                SELECT g.id AS gathering_id, g.time_slot_id
                FROM participant p
                JOIN gathering g ON g.id = p.gathering_id
                WHERE p.member_id = :memberId
                  AND p.status = 'JOINED'
                  AND p.left_at IS NULL
                  AND p.active_slot_id = g.time_slot_id
                  AND p.time_slot_id = g.time_slot_id
                  AND g.status IN ('EDITING', 'EDIT_LOCKED')
                  AND g.closed_at IS NULL
                ORDER BY g.id ASC
                """)
                .param("memberId", memberId)
                .query((rs, rowNum) -> new ActiveGathering(
                        rs.getLong("gathering_id"), rs.getLong("time_slot_id")))
                .list();
    }

    // 권한을 회수하면 이력은 남는다. 현재 유효한 소속만 매 요청마다 읽는다.
    public List<StaffStore> findStaffStores(long memberId) {
        return jdbc.sql("""
                SELECT store_id
                FROM store_staff
                WHERE member_id = :memberId
                  AND status = 'ACTIVE'
                  AND revoked_at IS NULL
                  AND revoked_by IS NULL
                ORDER BY store_id ASC
                """)
                .param("memberId", memberId)
                .query((rs, rowNum) -> new StaffStore(rs.getLong("store_id")))
                .list();
    }

    public record Profile(long memberId, String email, String name) {
        @Override
        public String toString() {
            return "Profile[redacted]";
        }
    }
}

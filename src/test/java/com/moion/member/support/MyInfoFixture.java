package com.moion.member.support;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

// 아직 API가 없는 모임과 직원 이력을 테스트 DB에 준비한다.
// 기존 검산 데이터와 섞이지 않게 이 테스트에서 발급된 키만 보관한다.
public class MyInfoFixture {

    private final JdbcTemplate jdbc;
    private final List<Long> stores = new ArrayList<>();
    private final List<Long> slots = new ArrayList<>();
    private final List<Long> gatherings = new ArrayList<>();
    private final List<Long> grants = new ArrayList<>();

    public MyInfoFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // 로그인에 사용하지 않는 운영자다. 회원 행은 SignupApiTestSupport가 마지막에 정리한다.
    public long operator() {
        return insert("""
                INSERT INTO member
                    (email, password_hash, name, di_hash, birth_date, auth_route, is_operator, status, created_at)
                VALUES ('me-admin@signup.test', 'unused', '운영자', SHA2('me-fixture-operator', 256),
                        '1990-01-01', 'MOCK', TRUE, 'ACTIVE', NOW(6))
                """);
    }

    public long store() {
        long id = insert("""
                INSERT INTO store (name, open_time, close_time, min_party, max_party, created_at)
                VALUES ('검증 매장', '11:00:00', '23:00:00', 2, 8, NOW(6))
                """);
        stores.add(id);
        return id;
    }

    public long slot(long storeId) {
        LocalDateTime start = LocalDateTime.of(2026, 12, 1, 18, 0).plusDays(slots.size());
        long id = insert("""
                INSERT INTO time_slot (store_id, starts_at, ends_at, capacity)
                VALUES (?, ?, ?, 20)
                """, storeId, start, start.plusMinutes(90));
        slots.add(id);
        return id;
    }

    public long gathering(long hostId, long slotId, String status) {
        long id = insert("""
                INSERT INTO gathering (host_member_id, time_slot_id, status, draft_revision, next_version, created_at)
                VALUES (?, ?, ?, 1, 1, NOW(6))
                """, hostId, slotId, status);
        gatherings.add(id);
        // 모임을 만든 사람도 참여자 한 명이다.
        join(id, hostId, slotId);
        return id;
    }

    public void join(long gatheringId, long memberId, long slotId) {
        jdbc.update("""
                INSERT INTO participant
                    (gathering_id, member_id, time_slot_id, status, reconfirm_from_revision, joined_at, active_slot_id)
                VALUES (?, ?, ?, 'JOINED', 1, NOW(6), ?)
                """, gatheringId, memberId, slotId, slotId);
    }

    public long grant(long memberId, long storeId, long operatorId) {
        long id = insert("""
                INSERT INTO store_staff (member_id, store_id, status, granted_by, granted_at)
                VALUES (?, ?, 'ACTIVE', ?, NOW(6))
                """, memberId, storeId, operatorId);
        grants.add(id);
        return id;
    }

    public void revoke(long grantId, long operatorId) {
        jdbc.update("""
                UPDATE store_staff SET status = 'REVOKED', revoked_by = ?, revoked_at = NOW(6)
                WHERE id = ?
                """, operatorId, grantId);
    }

    // 자식 행부터 지운다. 기존 회원과 이 테스트와 무관한 매장·모임은 건드리지 않는다.
    public void cleanUp() {
        grants.forEach(id -> jdbc.update("DELETE FROM store_staff WHERE id = ?", id));
        gatherings.forEach(id -> jdbc.update("DELETE FROM participant WHERE gathering_id = ?", id));
        gatherings.forEach(id -> jdbc.update("DELETE FROM gathering WHERE id = ?", id));
        slots.forEach(id -> jdbc.update("DELETE FROM time_slot WHERE id = ?", id));
        stores.forEach(id -> jdbc.update("DELETE FROM store WHERE id = ?", id));
    }

    // 자동 증가 키를 INSERT한 연결에서 받는다. MAX(id)로 마지막 행을 추측하지 않는다.
    private long insert(String sql, Object... args) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}

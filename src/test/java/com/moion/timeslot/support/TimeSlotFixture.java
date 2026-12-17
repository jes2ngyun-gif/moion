package com.moion.timeslot.support;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

// 회차 조회 테스트 데이터. 조회 대상 매장은 설정 ID(900001)로, 다른 매장은 자동 ID로 만든다.
// 검산 fixture(order-chain.sql)의 매장 1과 섞이지 않게 이 테스트가 만든 키만 지운다.
public class TimeSlotFixture {

    public static final long TARGET_STORE_ID = 900001;

    private final JdbcTemplate jdbc;
    private final List<Long> stores = new ArrayList<>();
    private final List<Long> slots = new ArrayList<>();

    public TimeSlotFixture(JdbcTemplate jdbc, long configuredStoreId) {
        if (configuredStoreId != TARGET_STORE_ID) {
            throw new IllegalStateException("테스트 매장 ID 설정이 다르다: " + configuredStoreId);
        }
        this.jdbc = jdbc;
    }

    // 영업 11:00~23:00, 1건당 2~8명
    public long targetStore() {
        return targetStore(LocalTime.of(11, 0), LocalTime.of(23, 0));
    }

    // 이미 같은 ID의 매장이 있으면 재사용하거나 지우지 않고 준비 실패로 알린다
    public long targetStore(LocalTime open, LocalTime close) {
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM store WHERE id = ?",
                Integer.class, TARGET_STORE_ID);
        if (existing == null || existing != 0) {
            throw new IllegalStateException("테스트 준비 실패: 매장 " + TARGET_STORE_ID + "이 이미 있다");
        }
        jdbc.update("""
                INSERT INTO store (id, name, open_time, close_time, min_party, max_party, created_at)
                VALUES (?, '회차 조회 검증 매장', ?, ?, 2, 8, NOW(6))
                """, TARGET_STORE_ID, open, close);
        stores.add(TARGET_STORE_ID);
        return TARGET_STORE_ID;
    }

    public long otherStore() {
        long id = insert("""
                INSERT INTO store (name, open_time, close_time, min_party, max_party, created_at)
                VALUES ('다른 매장', '11:00:00', '23:00:00', 3, 6, NOW(6))
                """);
        if (id == TARGET_STORE_ID) {
            throw new IllegalStateException("다른 매장이 조회 대상 ID를 받았다");
        }
        stores.add(id);
        return id;
    }

    // 90분 회차
    public long slot(long storeId, LocalDateTime startsAt, int capacity, int securedCount) {
        long id = insert("""
                INSERT INTO time_slot (store_id, starts_at, ends_at, capacity, secured_count)
                VALUES (?, ?, ?, ?, ?)
                """, storeId, startsAt, startsAt.plusMinutes(90), capacity, securedCount);
        slots.add(id);
        return id;
    }

    public int securedCount(long slotId) {
        Integer count = jdbc.queryForObject("SELECT secured_count FROM time_slot WHERE id = ?",
                Integer.class, slotId);
        return count == null ? -1 : count;
    }

    // 회차부터 지운다
    public void cleanUp() {
        slots.forEach(id -> jdbc.update("DELETE FROM time_slot WHERE id = ?", id));
        stores.forEach(id -> jdbc.update("DELETE FROM store WHERE id = ?", id));
    }

    // 자동 증가 키를 INSERT한 연결에서 받는다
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

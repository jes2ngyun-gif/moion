package com.moion.gathering.repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

// 모임 행과, 모임을 만들 때 확인하는 매장·회차
@Repository
public class GatheringRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    public GatheringRepository(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    // 매장에서 시작하는 LEFT JOIN이라 결과로 세 경우를 구분한다
    // 결과 없음: 설정한 매장이 없다 / 회차 ID가 null: 그 매장에 그 회차가 없다(다른 매장의 회차 포함) / 그 밖: 회차 확인
    public Optional<SlotRow> findSlotForStore(long storeId, long slotId) {
        return jdbc.sql("""
                SELECT s.open_time, s.close_time, ts.id AS time_slot_id, ts.starts_at
                FROM store s
                LEFT JOIN time_slot ts ON ts.store_id = s.id AND ts.id = :slotId
                WHERE s.id = :storeId
                """)
                .param("storeId", storeId)
                .param("slotId", slotId)
                .query((rs, rowNum) -> new SlotRow(
                        rs.getObject("open_time", LocalTime.class),
                        rs.getObject("close_time", LocalTime.class),
                        // getLong은 NULL을 0으로 바꾸므로 회차 유무는 Long으로 읽어 확인한다
                        rs.getObject("time_slot_id", Long.class),
                        rs.getObject("starts_at", LocalDateTime.class)))
                .optional();
    }

    // 새 모임 ID를 INSERT한 연결에서 바로 받는다
    // next_version은 다음 주문서 버전이다. 최초 링크 발급이나 참여로 올리지 않는다
    public long insertGathering(long hostMemberId, long slotId, LocalDateTime createdAt) {
        var keys = new GeneratedKeyHolder();
        int inserted = template.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO gathering
                        (host_member_id, time_slot_id, status, draft_revision, next_version, created_at, closed_at)
                    VALUES (?, ?, 'EDITING', 1, 1, ?, NULL)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, hostMemberId);
            statement.setLong(2, slotId);
            statement.setObject(3, createdAt);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (inserted != 1 || id == null) {
            throw new IllegalStateException("모임을 저장하지 못했습니다.");
        }
        return id.longValue();
    }

    // 매장 영업시간과 선택적 회차. 그 매장에 회차가 없으면 timeSlotId와 startsAt이 null이다
    public record SlotRow(LocalTime openTime, LocalTime closeTime, Long timeSlotId, LocalDateTime startsAt) {
    }
}

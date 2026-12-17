package com.moion.timeslot.repository;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// 매장 한 곳과 그 매장의 하루 회차를 한 번에 읽는다. 회차 수가 늘어도 쿼리는 1회다
@Repository
public class TimeSlotQueryRepository {

    private final JdbcClient jdbc;

    public TimeSlotQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 매장에서 시작하는 LEFT JOIN이라 결과로 세 경우를 구분한다.
    // 0행: 설정한 매장이 없다 / 1행이고 회차 없음: 그날 회차가 없다 / 그 밖: 회차마다 1행
    // 날짜 조건은 ON에 둬야 회차가 없는 날에도 매장 행이 남는다
    public List<SlotRow> findByStoreAndPeriod(long storeId, LocalDateTime fromInclusive, LocalDateTime toExclusive) {
        return jdbc.sql("""
                SELECT s.open_time, s.close_time, s.min_party, s.max_party,
                       ts.id AS time_slot_id, ts.starts_at, ts.ends_at,
                       ts.capacity, ts.secured_count
                FROM store s
                LEFT JOIN time_slot ts
                       ON ts.store_id = s.id
                      AND ts.starts_at >= :fromInclusive
                      AND ts.starts_at < :toExclusive
                WHERE s.id = :storeId
                ORDER BY ts.starts_at ASC, ts.id ASC
                """)
                .param("storeId", storeId)
                .param("fromInclusive", fromInclusive)
                .param("toExclusive", toExclusive)
                .query((rs, rowNum) -> {
                    // DATETIME(6)·TIME은 서울 현지 시각 그대로 읽는다. 드라이버 시간대 변환을 거치지 않는다
                    LocalTime open = rs.getObject("open_time", LocalTime.class);
                    LocalTime close = rs.getObject("close_time", LocalTime.class);
                    int minParty = rs.getInt("min_party");
                    int maxParty = rs.getInt("max_party");
                    // getLong은 NULL을 0으로 바꾸므로 회차 유무는 Long으로 읽어 확인한다
                    Long timeSlotId = rs.getObject("time_slot_id", Long.class);
                    if (timeSlotId == null) {
                        return new SlotRow(open, close, minParty, maxParty, null);
                    }
                    return new SlotRow(open, close, minParty, maxParty, new Slot(timeSlotId,
                            rs.getObject("starts_at", LocalDateTime.class),
                            rs.getObject("ends_at", LocalDateTime.class),
                            rs.getInt("capacity"), rs.getInt("secured_count")));
                })
                .list();
    }

    // 매장 설정과 선택적 회차. 회차가 없는 날의 매장 행은 slot이 null이다
    public record SlotRow(LocalTime openTime, LocalTime closeTime, int minParty, int maxParty, Slot slot) {
    }

    public record Slot(long id, LocalDateTime startsAt, LocalDateTime endsAt, int capacity, int securedCount) {
    }
}

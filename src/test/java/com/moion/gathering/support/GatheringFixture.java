package com.moion.gathering.support;

import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

// 모임 생성 테스트가 만든 행을 읽고 지운다. 테스트 회원(@signup.test)이 만든 모임만 다룬다
public class GatheringFixture {

    private final JdbcTemplate jdbc;

    public GatheringFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int gatheringCount(long hostMemberId) {
        return count("SELECT COUNT(*) FROM gathering WHERE host_member_id = ?", hostMemberId);
    }

    public int participantCount(long memberId) {
        return count("SELECT COUNT(*) FROM participant WHERE member_id = ?", memberId);
    }

    public int linkCount(long hostMemberId) {
        return count("""
                SELECT COUNT(*) FROM invite_link il JOIN gathering g ON g.id = il.gathering_id
                WHERE g.host_member_id = ?
                """, hostMemberId);
    }

    public Map<String, Object> gathering(long gatheringId) {
        return jdbc.queryForMap("SELECT * FROM gathering WHERE id = ?", gatheringId);
    }

    public Map<String, Object> participant(long gatheringId) {
        return jdbc.queryForMap("SELECT * FROM participant WHERE gathering_id = ?", gatheringId);
    }

    public Map<String, Object> link(long gatheringId) {
        return jdbc.queryForMap("SELECT * FROM invite_link WHERE gathering_id = ?", gatheringId);
    }

    // 좌석·주문서·요청·예약·알림 건수를 한 줄로 만든다. 생성 전후가 같아야 한다
    public String untouchedCounts() {
        return jdbc.queryForObject("""
                SELECT CONCAT_WS('/',
                    (SELECT COALESCE(SUM(secured_count), 0) FROM time_slot),
                    (SELECT COUNT(*) FROM order_sheet),
                    (SELECT COUNT(*) FROM store_request),
                    (SELECT COUNT(*) FROM reservation),
                    (SELECT COUNT(*) FROM notification),
                    (SELECT COUNT(*) FROM store_inbox))
                """, String.class);
    }

    // 자식부터 지운다: 링크 -> 참여 -> 모임. 회차·매장·회원은 각자의 정리 코드가 그 뒤에 지운다
    public void cleanUp() {
        jdbc.update("""
                DELETE il FROM invite_link il
                JOIN gathering g ON g.id = il.gathering_id
                JOIN member m ON m.id = g.host_member_id
                WHERE m.email LIKE '%@signup.test'
                """);
        jdbc.update("""
                DELETE p FROM participant p
                JOIN member m ON m.id = p.member_id
                WHERE m.email LIKE '%@signup.test'
                """);
        jdbc.update("""
                DELETE g FROM gathering g
                JOIN member m ON m.id = g.host_member_id
                WHERE m.email LIKE '%@signup.test'
                """);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? -1 : value;
    }
}

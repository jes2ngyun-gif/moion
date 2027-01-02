package com.moion.gathering.repository;

import java.sql.Types;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

// 무슨 일이 있었는지(업무 사건)와, 그 일로 손님과 매장에 남기는 안내
@Repository
public class StoreRequestNoticeRepository {

    private final JdbcClient jdbc;

    public StoreRequestNoticeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 이 버전으로 확인 요청을 이미 안내했으면 그 사건 번호. 같은 키로 다른 사건이 남아 있으면 멈춘다
    public Optional<Long> findReminder(String key, String eventType, long gatheringId) {
        return jdbc.sql("""
                SELECT id, event_type, dedup_key, gathering_id,
                       (store_request_id IS NULL AND reservation_id IS NULL AND payment_id IS NULL) AS standalone
                FROM business_event
                WHERE dedup_key = :key
                """)
                .param("key", key)
                .query((rs, rowNum) -> {
                    boolean expected = eventType.equals(rs.getString("event_type"))
                            && key.equals(rs.getString("dedup_key"))
                            && rs.getLong("gathering_id") == gatheringId && rs.getBoolean("standalone");
                    if (!expected) {
                        throw new IllegalStateException("확인 요청 기록이 모임과 맞지 않습니다. gatheringId=" + gatheringId);
                    }
                    return rs.getLong("id");
                })
                .optional();
    }

    // 같은 키의 사건은 한 번만 저장된다(business_event_u1). 매장 요청과 무관한 사건이면 storeRequestId는 null이다
    public long insertEvent(String eventType, String key, long gatheringId, Long storeRequestId,
                            LocalDateTime recordedAt) {
        var keys = new GeneratedKeyHolder();
        int inserted = jdbc.sql("""
                INSERT INTO business_event
                    (event_type, dedup_key, gathering_id, reservation_id, store_request_id, payment_id, recorded_at)
                VALUES (:type, :key, :g, NULL, :request, NULL, :t)
                """)
                .param("type", eventType)
                .param("key", key)
                .param("g", gatheringId)
                .param("request", storeRequestId, Types.BIGINT)
                .param("t", recordedAt)
                .update(keys);
        Number id = keys.getKey();
        if (inserted != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("업무 사건을 저장하지 못했습니다. gatheringId=" + gatheringId);
        }
        return id.longValue();
    }

    // 이 사건으로 이미 알림을 받은 회원
    public Set<Long> findNotifiedMemberIds(long eventId, String notificationType) {
        return new HashSet<>(jdbc.sql("""
                SELECT recipient_member_id
                FROM notification
                WHERE source_type = 'EVENT' AND source_id = :event AND notification_type = :type
                """)
                .param("event", eventId)
                .param("type", notificationType)
                .query(Long.class)
                .list());
    }

    // 읽지 않은 알림 한 건. 언제까지라는 기한이 없는 안내면 deadlineAt은 null이다
    public void insertNotification(long eventId, String notificationType, long memberId, String summary,
                                   LocalDateTime deadlineAt, LocalDateTime createdAt) {
        int inserted = jdbc.sql("""
                INSERT INTO notification
                    (source_type, source_id, notification_type, recipient_member_id, summary,
                     deadline_at, created_at, read_at)
                VALUES ('EVENT', :event, :type, :member, :summary, :deadline, :t, NULL)
                """)
                .param("event", eventId)
                .param("type", notificationType)
                .param("member", memberId)
                .param("summary", summary)
                .param("deadline", deadlineAt, Types.TIMESTAMP)
                .param("t", createdAt)
                .update();
        requireOneRow(inserted, eventId);
    }

    // 매장이 처리할 일 한 건. 직원이 몇 명이든 매장에 하나만 남는다
    public void insertInbox(long storeId, long storeRequestId, LocalDateTime createdAt) {
        int inserted = jdbc.sql("""
                INSERT INTO store_inbox
                    (store_id, source_type, source_id, item_type, status, created_at, handled_by, handled_at)
                VALUES (:store, 'STORE_REQUEST', :request, 'STORE_REQUEST_CREATED', 'OPEN', :t, NULL, NULL)
                """)
                .param("store", storeId)
                .param("request", storeRequestId)
                .param("t", createdAt)
                .update();
        requireOneRow(inserted, storeRequestId);
    }

    private static void requireOneRow(int inserted, long sourceId) {
        if (inserted != 1) {
            throw new IllegalStateException("안내를 저장하지 못했습니다. sourceId=" + sourceId);
        }
    }
}

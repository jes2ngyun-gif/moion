package com.moion.gathering.repository;

import com.moion.timeslot.domain.RequestWindow;
import org.flywaydb.core.api.logging.ProgressBar.Progress;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;
import java.util.Set;

// 매장 수락 요청과, 요청을 받아도 되는지 판단할 때 읽는 값
@Repository
public class StoreRequestRepository {

    private final JdbcClient jdbc;

    public StoreRequestRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 이 회원이 참여한 모임의 예약자 번호. 없는 모임, 다른 매장의 모임, 나간 모임이면 비어 있다
    // 결제 만료로 끝난 모임도 찾는다. 나가지 않은 예약자는 예전 요청의 결과를 볼 수 있어야 한다
    public Optional<Long> findParticipantHostId(long memberId, long gatheringId, long storeId) {
        return jdbc.sql("""
                SELECT g.host_member_id
                FROM gathering g
                JOIN participant p ON p.gathering_id = g.id AND p.member_id = :me
                JOIN time_slot ts ON ts.id = g.time_slot_id AND ts.store_id = :store
                WHERE g.id = :g
                  AND p.status = 'JOINED' AND p.left_at IS NULL
                  AND p.time_slot_id = g.time_slot_id
                  AND (
                      (g.status IN ('EDITING', 'EDIT_LOCKED') AND g.closed_at IS NULL
                        AND p.active_slot_id = g.time_slot_id)
                      OR
                      (g.status = 'CLOSED' AND g.closed_at IS NOT NULL
                          AND p.active_slot_id IS NULL)
                      )
                      """)
                .param("me", memberId)
                .param("store", storeId)
                .param("g", gatheringId)
                .query(Long.class)
                .optional();
    }

    // 같은 모임·같은 버전으로 이미 접수한 요청. 결과나 주문서 상태로 거르지 않는다. 거절된 요청도 그대로 돌려준다
    // LEFT JOIN이라 "접수한 적 없음"(줄 없음)과 "접수했는데 연결이 깨짐"(null이 있는 줄)을 구분할 수 있다
    public Optional<CreatedRow> findCreated(String key) {
        return jdbc.sql("""
                SELECT b.event_type, b.dedup_key, b.gathering_id AS event_gathering_id,
                       b.store_request_id AS event_request_id, b.reservation_id AS event_reservation_id,
                       b.payment_id AS event_payment_id, b.recorded_at,
                       r.id AS request_id, r.result, r.requested_at, r.response_deadline,
                       o.id AS sheet_id, o.gathering_id AS sheet_gathering_id, o.version, o.visitor_count,
                       o.total_amount, o.time_slot_id, ts.store_id, ts.starts_at, ts.ends_at
                FROM business_event b
                LEFT JOIN store_request r ON r.id = b.store_request_id
                LEFT JOIN order_sheet o ON o.id = r.order_sheet_id
                LEFT JOIN time_slot ts ON ts.id = o.time_slot_id
                WHERE b.dedup_key = :key
                """)
                .param("key", key)
                .query((rs, rowNum) -> new CreatedRow(
                        rs.getString("event_type"),
                        rs.getString("dedup_key"),
                        rs.getLong("event_gathering_id"),
                        rs.getObject("event_request_id", Long.class),
                        rs.getObject("event_reservation_id", Long.class),
                        rs.getObject("event_payment_id", Long.class),
                        rs.getObject("recorded_at", LocalDateTime.class),
                        rs.getObject("request_id", Long.class),
                        rs.getString("result"),
                        rs.getObject("requested_at", LocalDateTime.class),
                        rs.getObject("response_deadline", LocalDateTime.class),
                        rs.getObject("sheet_id", Long.class),
                        rs.getObject("sheet_gathering_id", Long.class),
                        rs.getInt("version"),
                        rs.getInt("visitor_count"),
                        rs.getLong("total_amount"),
                        rs.getLong("time_slot_id"),
                        rs.getObject("store_id", Long.class),
                        rs.getObject("starts_at", LocalDateTime.class),
                        rs.getObject("ends_at", LocalDateTime.class)))
                .optional();
    }

    // 이 모임에 아직 끝나지 않은 요청·예약이 있는지, 무효로 바꾸지 않은 주문서가 남았는지 함께 본다
    // 응답 기한이 지났어도 만료로 기록하기 전이면 진행 중이다
    public Progress findProgress(long gatheringId) {
        return jdbc.sql("""
                SELECT EXISTS (
                           SELECT 1
                           FROM order_sheet o
                           JOIN store_request r ON r.order_sheet_id = o.id
                           LEFT JOIN reservation z ON z.store_request_id = r.id AND z.order_sheet_id = o.id
                           WHERE o.gathering_id = :g
                             AND (r.result = 'PENDING' OR z.status IN ('PAYMENT_PENDING', 'CONFIRMED'))
                       ) AS has_active,
                       EXISTS (
                           SELECT 1 FROM order_sheet o
                           WHERE o.gathering_id = :g AND o.status = 'VALID'
                       ) AS has_valid_sheet
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new Progress(rs.getBoolean("has_active"), rs.getBoolean("has_valid_sheet")))
                .single();
    }

    // 회차와 매장 설정. 접수가 끝날 때까지 매장의 영업시간과 인원 기준이 바뀌지 않게 매장 행만 잡아 둔다
    // 좌석은 매장이 수락할 때 확보하므로 여기서는 읽지도 잠그지도 않는다
    public Optional<RequestSlot> findRequestSlot(long storeId, long slotId) {
        return jdbc.sql("""
                SELECT ts.starts_at, ts.ends_at, s.open_time, s.close_time, s.min_party, s.max_party
                FROM time_slot ts JOIN store s ON s.id = ts.store_id
                WHERE ts.id = :slot AND s.id = :store
                FOR SHARE OF s
                """)
                .param("slot", slotId)
                .param("store", storeId)
                .query((rs, rowNum) -> new RequestSlot(
                        rs.getObject("starts_at", LocalDateTime.class),
                        rs.getObject("ends_at", LocalDateTime.class),
                        rs.getObject("open_time", LocalTime.class),
                        rs.getObject("close_time", LocalTime.class),
                        rs.getInt("min_party"),
                        rs.getInt("max_party")))
                .optional();
    }

    // 응답을 기다리는 요청. 주문서 한 장에 요청은 한 건뿐이다(store_request_u1)
    public long insertPending(long orderSheetId, LocalDateTime requestedAt, LocalDateTime responseDeadline) {
        var keys = new GeneratedKeyHolder();
        int inserted = jdbc.sql("""
                INSERT INTO store_request
                    (order_sheet_id, requested_at, response_deadline, result,
                     responded_at, responded_by, reject_reason)
                VALUES (:o, :t, :deadline, 'PENDING', NULL, NULL, NULL)
                """)
                .param("o", orderSheetId)
                .param("t", requestedAt)
                .param("deadline", responseDeadline)
                .update(keys);
        Number id = keys.getKey();
        if (inserted != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("매장 요청을 저장하지 못했습니다. orderSheetId=" + orderSheetId);
        }
        return id.longValue();
    }

    // 접수 기록과 거기에 연결된 요청·주문서·회차. 연결이 끊긴 곳은 null이다
    public record CreatedRow(String eventType, String key, long eventGatheringId, Long eventRequestId,
                             Long eventReservationId, Long eventPaymentId, LocalDateTime recordedAt,
                             Long requestId, String result, LocalDateTime requestedAt,
                             LocalDateTime responseDeadline, Long sheetId, Long sheetGatheringId, int version,
                             int visitorCount, long totalAmount, long timeSlotId, Long storeId,
                             LocalDateTime startsAt, LocalDateTime endsAt) {

        public static final String EVENT_TYPE = "STORE_REQUEST_CREATED";
        private static final Set<String> RESULTS =
                Set.of("PENDING", "ACCEPTED", "REJECTED", "CANCELED_BY_HOST", "EXPIRED");

        // 이 모임이 그 키로 접수한 요청이 맞는가. 하나라도 어긋나면 남의 요청을 보여 줄 수 있어 쓰지 않는다
        // 모임의 지금 회차와는 비교하지 않는다. 접수한 뒤에 회차를 바꿨을 수 있다
        public boolean belongsTo(String expectedKey, long gatheringId, long expectedStoreId) {
            boolean linked = requestId != null && sheetId != null && storeId != null;
            return linked
                    && EVENT_TYPE.equals(eventType) && expectedKey.equals(key)
                    && eventGatheringId == gatheringId && sheetGatheringId == gatheringId
                    && storeId == expectedStoreId && requestId.equals(eventRequestId)
                    && eventReservationId == null && eventPaymentId == null
                    && RESULTS.contains(result)
                    && version > 0 && visitorCount > 0 && totalAmount > 0
                    && requestedAt.equals(recordedAt)
                    && responseDeadline.equals(RequestWindow.responseDeadlineAt(requestedAt));
        }
    }

    public record Progress(boolean hasActive, boolean hasValidSheet) {
    }

    public record RequestSlot(LocalDateTime startsAt, LocalDateTime endsAt, LocalTime openTime, LocalTime closeTime,
                              int minParty, int maxParty) {
    }
}

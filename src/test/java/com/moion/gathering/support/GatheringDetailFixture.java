package com.moion.gathering.support;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

// 아직 API가 없는 참여·차단·장바구니·주문서·예약을 SQL로 준비한다
// 모임은 실제 생성 API로 만들고, 여기서는 그 모임에 딸린 행만 넣고 지운다
public class GatheringDetailFixture {

    private final JdbcTemplate jdbc;
    private final List<Long> gatherings = new ArrayList<>();
    private final List<Long> menus = new ArrayList<>();

    public GatheringDetailFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // 정리할 모임으로 등록한다
    public long track(long gatheringId) {
        gatherings.add(gatheringId);
        return gatheringId;
    }

    public long join(long gatheringId, long memberId, long slotId, LocalDateTime joinedAt) {
        return join(gatheringId, memberId, slotId, joinedAt, slotId);
    }

    // activeSlotId를 null로 넣으면 같은 회차 중복을 막는 유일 키를 피한 비정상 참여가 된다
    public long join(long gatheringId, long memberId, long slotId, LocalDateTime joinedAt, Long activeSlotId) {
        return insert("""
                INSERT INTO participant
                    (gathering_id, member_id, time_slot_id, status, reconfirm_from_revision, joined_at, active_slot_id)
                VALUES (?, ?, ?, 'JOINED', 1, ?, ?)
                """, gatheringId, memberId, slotId, joinedAt, activeSlotId);
    }

    // status는 LEFT(나감) 또는 KICKED(내보냄)
    public void leave(long gatheringId, long memberId, String status) {
        jdbc.update("""
                UPDATE participant SET status = ?, left_at = NOW(6), active_slot_id = NULL
                WHERE gathering_id = ? AND member_id = ?
                """, status, gatheringId, memberId);
    }

    public void rejoin(long gatheringId, long memberId, LocalDateTime joinedAt) {
        jdbc.update("""
                UPDATE participant
                SET status = 'JOINED', left_at = NULL, active_slot_id = time_slot_id, joined_at = ?
                WHERE gathering_id = ? AND member_id = ?
                """, joinedAt, gatheringId, memberId);
    }

    // shareUnits 0은 방문하지만 돈을 나눠 내지 않는 동반인
    public void companion(long participantId, int shareUnits) {
        insert("INSERT INTO companion (participant_id, share_units) VALUES (?, ?)", participantId, shareUnits);
    }

    public long menu(long storeId, String name, long price) {
        return menu(storeId, name, price, true, false, "ON_SALE");
    }

    public long menu(long storeId, String name, long price, boolean preorderable, boolean alcohol, String status) {
        long id = insert("""
                INSERT INTO menu (store_id, name, price, is_preorderable, is_alcohol, status)
                VALUES (?, ?, ?, ?, ?, ?)
                """, storeId, name, price, preorderable, alcohol, status);
        menus.add(id);
        return id;
    }

    public void cart(long gatheringId, long menuId, int quantity, long memberId) {
        insert("""
                INSERT INTO cart_item (gathering_id, menu_id, quantity, updated_by, updated_at)
                VALUES (?, ?, ?, ?, NOW(6))
                """, gatheringId, menuId, quantity, memberId);
    }

    public long block(long gatheringId, long memberId, long hostId) {
        return insert("""
                INSERT INTO gathering_block (gathering_id, member_id, blocked_by, blocked_at)
                VALUES (?, ?, ?, NOW(6))
                """, gatheringId, memberId, hostId);
    }

    public void unblock(long blockId) {
        jdbc.update("UPDATE gathering_block SET unblocked_at = NOW(6) WHERE id = ?", blockId);
    }

    // status는 REVOKED(폐기) 또는 CLOSED_BY_CONFIRM(확정으로 닫힘)
    public void closeLink(long gatheringId, String status) {
        jdbc.update("""
                UPDATE invite_link SET status = ?, ended_at = NOW(6)
                WHERE gathering_id = ? AND status = 'VALID'
                """, status, gatheringId);
    }

    public void link(long gatheringId, int version, String token) {
        insert("""
                INSERT INTO invite_link (gathering_id, version, token, status, issued_at)
                VALUES (?, ?, ?, 'VALID', NOW(6))
                """, gatheringId, version, token);
    }

    // 메뉴 확정을 흉내 낸다: 편집을 잠그고 초대 링크를 닫는다
    public void lock(long gatheringId) {
        closeLink(gatheringId, "CLOSED_BY_CONFIRM");
        jdbc.update("UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", gatheringId);
    }

    // 매장 거절 뒤 편집 복귀를 흉내 낸다: 주문서를 무효로 바꾼다. 닫힌 링크는 그대로다
    public void reopen(long gatheringId) {
        jdbc.update("""
                UPDATE order_sheet SET status = 'VOIDED', voided_at = NOW(6), void_reason = '매장 거절'
                WHERE gathering_id = ? AND status = 'VALID'
                """, gatheringId);
        jdbc.update("UPDATE gathering SET status = 'EDITING' WHERE id = ?", gatheringId);
    }

    public long orderSheet(long gatheringId, int version, long slotId, int visitorCount, long totalAmount) {
        return insert("""
                INSERT INTO order_sheet
                    (gathering_id, version, time_slot_id, visitor_count, share_count, total_amount, status, confirmed_at)
                VALUES (?, ?, ?, ?, ?, ?, 'VALID', NOW(6))
                """, gatheringId, version, slotId, visitorCount, visitorCount, totalAmount);
    }

    public void orderItem(long orderSheetId, long menuId, String name, long unitPrice, int quantity) {
        insert("""
                INSERT INTO order_sheet_item (order_sheet_id, menu_id, menu_name, unit_price, quantity, line_amount)
                VALUES (?, ?, ?, ?, ?, ?)
                """, orderSheetId, menuId, name, unitPrice, quantity, unitPrice * quantity);
    }

    // 결제자 몫은 본인의 금액 확인 기록이 있어야 저장된다. 모임의 현재 분담안(주문 내용) 버전으로 함께 넣는다
    public void payer(long gatheringId, long orderSheetId, long slotId, long memberId, int shareUnits, long amount) {
        jdbc.update("""
                INSERT IGNORE INTO amount_confirmation
                    (gathering_id, member_id, draft_revision, time_slot_id, amount, share_units,
                     full_refund_minutes_before, cancel_penalty_rate, noshow_penalty_rate, confirmed_at)
                VALUES (?, ?, 1, ?, ?, ?, 60, 15, 20, NOW(6))
                """, gatheringId, memberId, slotId, amount, shareUnits);
        Long confirmationId = jdbc.queryForObject("""
                SELECT id FROM amount_confirmation WHERE gathering_id = ? AND member_id = ? AND draft_revision = 1
                """, Long.class, gatheringId, memberId);
        insert("""
                INSERT INTO payer_share (order_sheet_id, member_id, share_units, amount, is_host, amount_confirmation_id)
                VALUES (?, ?, ?, ?, FALSE, ?)
                """, orderSheetId, memberId, shareUnits, amount, confirmationId);
    }

    public long storeRequest(long orderSheetId, String result) {
        return insert("""
                INSERT INTO store_request (order_sheet_id, requested_at, response_deadline, result)
                VALUES (?, NOW(6), NOW(6) + INTERVAL 60 MINUTE, ?)
                """, orderSheetId, result);
    }

    public long reservation(long storeRequestId, long orderSheetId, int visitorCount) {
        return insert("""
                INSERT INTO reservation
                    (store_request_id, order_sheet_id, secured_visitor_count, payment_start_deadline,
                     payment_deadline, status)
                VALUES (?, ?, ?, NOW(6), NOW(6), 'PAYMENT_PENDING')
                """, storeRequestId, orderSheetId, visitorCount);
    }

    // 업무 사건 한 건. 매장 요청과 이어지지 않은 사건이면 storeRequestId는 null이다
    public long event(String type, String key, long gatheringId, Long storeRequestId) {
        return insert("""
                INSERT INTO business_event (event_type, dedup_key, gathering_id, store_request_id, recorded_at)
                VALUES (?, ?, ?, ?, NOW(6))
                """, type, key, gatheringId, storeRequestId);
    }

    // 자식부터 지운다. 참여·링크·모임은 GatheringFixture가 이 뒤에 지운다
    // 알림과 업무함은 외래 키 없이 번호로만 이어져 있다. 가리키는 사건과 요청이 남아 있을 때 먼저 지운다
    public void cleanUp() {
        String sheets = "(SELECT id FROM order_sheet WHERE gathering_id = ?)";
        for (long id : gatherings) {
            jdbc.update("""
                    DELETE FROM notification
                    WHERE source_type = 'EVENT' AND source_id IN (SELECT id FROM business_event WHERE gathering_id = ?)
                    """, id);
            jdbc.update("DELETE FROM store_inbox WHERE source_type = 'STORE_REQUEST' AND source_id IN "
                    + "(SELECT id FROM store_request WHERE order_sheet_id IN " + sheets + ")", id);
            jdbc.update("DELETE FROM business_event WHERE gathering_id = ?", id);
        }
        for (long id : gatherings) {
            jdbc.update("DELETE FROM reservation WHERE order_sheet_id IN " + sheets, id);
            jdbc.update("DELETE FROM store_request WHERE order_sheet_id IN " + sheets, id);
            jdbc.update("DELETE FROM payer_share WHERE order_sheet_id IN " + sheets, id);
            jdbc.update("DELETE FROM order_sheet_item WHERE order_sheet_id IN " + sheets, id);
            jdbc.update("DELETE FROM order_sheet WHERE gathering_id = ?", id);
            jdbc.update("DELETE FROM amount_confirmation WHERE gathering_id = ?", id);
            jdbc.update("DELETE FROM share_exclusion_consent WHERE gathering_id = ?", id);
            jdbc.update("DELETE FROM cart_item WHERE gathering_id = ?", id);
            jdbc.update("DELETE FROM gathering_block WHERE gathering_id = ?", id);
            jdbc.update("""
                    DELETE FROM companion
                    WHERE participant_id IN (SELECT id FROM participant WHERE gathering_id = ?)
                    """, id);
        }
        menus.forEach(id -> jdbc.update("DELETE FROM menu WHERE id = ?", id));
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

package com.moion.gathering.repository;

import com.moion.gathering.dto.GatheringDetailResponse.BlockedMember;
import com.moion.gathering.dto.GatheringDetailResponse.CartItem;
import com.moion.gathering.dto.GatheringDetailResponse.MenuItem;
import com.moion.gathering.dto.GatheringDetailResponse.OrderItem;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// 모임 상세 조회. 목록마다 따로 읽는다. 한 번에 조인하면 메뉴 수와 차단 수를 곱한 만큼 행이 늘어난다
@Repository
public class GatheringDetailQueryRepository {

    private final JdbcClient jdbc;

    public GatheringDetailQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 모임을 읽는 조건에 본인의 현재 참여를 함께 건다. 모임만 먼저 읽고 자바에서 거르지 않는다
    // 결과가 없으면 없는 모임, 종료된 모임, 남의 모임, 나간 모임 중 무엇인지 구분하지 않는다
    public Optional<AccessibleGathering> findAccessible(long memberId, long gatheringId, long storeId) {
        return jdbc.sql("""
                SELECT g.id, g.host_member_id, g.status, g.draft_revision, g.time_slot_id,
                       p.joined_at, ts.starts_at, s.open_time, s.close_time
                FROM gathering g
                JOIN participant p ON p.gathering_id = g.id AND p.member_id = :me
                JOIN time_slot ts ON ts.id = g.time_slot_id
                JOIN store s ON s.id = ts.store_id AND s.id = :storeId
                WHERE g.id = :g AND g.closed_at IS NULL AND g.status IN ('EDITING', 'EDIT_LOCKED')
                  AND p.status = 'JOINED' AND p.left_at IS NULL
                  AND p.time_slot_id = g.time_slot_id AND p.active_slot_id = g.time_slot_id
                """)
                .param("me", memberId)
                .param("g", gatheringId)
                .param("storeId", storeId)
                .query((rs, rowNum) -> new AccessibleGathering(
                        rs.getLong("id"),
                        rs.getLong("host_member_id"),
                        rs.getString("status"),
                        rs.getInt("draft_revision"),
                        rs.getLong("time_slot_id"),
                        rs.getObject("joined_at", LocalDateTime.class),
                        rs.getObject("starts_at", LocalDateTime.class),
                        rs.getObject("open_time", LocalTime.class),
                        rs.getObject("close_time", LocalTime.class)))
                .optional();
    }

    // 지금 담을 수 있는 메뉴: 판매 중이고 선주문할 수 있으며 주류가 아니다
    public List<MenuItem> findOrderableMenus(long storeId) {
        return jdbc.sql("""
                SELECT id, name, price
                FROM menu
                WHERE store_id = :storeId AND status = 'ON_SALE'
                  AND is_preorderable = TRUE AND is_alcohol = FALSE
                ORDER BY id
                """)
                .param("storeId", storeId)
                .query((rs, rowNum) -> new MenuItem(
                        rs.getLong("id"), rs.getString("name"), rs.getLong("price")))
                .list();
    }

    // 담아 둔 뒤 판매가 중지된 메뉴도 수량을 그대로 보여 준다. 조회가 장바구니를 고치지 않는다
    public List<CartItem> findCartItems(long gatheringId, long storeId) {
        return jdbc.sql("""
                SELECT c.menu_id, c.quantity, m.store_id
                FROM cart_item c JOIN menu m ON m.id = c.menu_id
                WHERE c.gathering_id = :g
                ORDER BY c.menu_id
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> {
                    requireSameStore(rs.getLong("store_id"), storeId);
                    return new CartItem(rs.getLong("menu_id"), rs.getInt("quantity"));
                })
                .list();
    }

    // 해제하지 않은 차단만 읽는다
    public List<BlockedMember> findBlockedMembers(long gatheringId) {
        return jdbc.sql("""
                SELECT b.id, b.member_id, m.name
                FROM gathering_block b JOIN member m ON m.id = b.member_id
                WHERE b.gathering_id = :g AND b.unblocked_at IS NULL
                ORDER BY b.id
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new BlockedMember(
                        rs.getLong("member_id"), rs.getLong("id"), rs.getString("name")))
                .list();
    }

    // 현재 회차의 유효한 주문서와 거기에 연결된 요청·예약. 이전 시도의 주문서와 예약은 나오지 않는다
    // 정상이면 한 건이다. 한 건인지는 호출하는 쪽이 확인할 수 있게 목록으로 돌려준다
    public List<ValidOrderSheet> findValidOrderSheets(long gatheringId, long slotId) {
        return jdbc.sql("""
                SELECT os.id, os.version, os.visitor_count, os.total_amount,
                       (SELECT COUNT(*) FROM payer_share ps WHERE ps.order_sheet_id = os.id) AS payer_count,
                       sr.id AS store_request_id, r.id AS reservation_id
                FROM order_sheet os
                LEFT JOIN store_request sr ON sr.order_sheet_id = os.id
                LEFT JOIN reservation r ON r.store_request_id = sr.id AND r.order_sheet_id = os.id
                WHERE os.gathering_id = :g AND os.time_slot_id = :slotId
                  AND os.status = 'VALID' AND os.voided_at IS NULL
                """)
                .param("g", gatheringId)
                .param("slotId", slotId)
                .query((rs, rowNum) -> new ValidOrderSheet(
                        rs.getLong("id"),
                        rs.getInt("version"),
                        rs.getInt("visitor_count"),
                        rs.getInt("payer_count"),
                        rs.getLong("total_amount"),
                        // getLong은 NULL을 0으로 바꾸므로 아직 없는 요청·예약은 Long으로 읽는다
                        rs.getObject("store_request_id", Long.class),
                        rs.getObject("reservation_id", Long.class)))
                .list();
    }

    // 이름·단가·금액은 주문서에 복사해 둔 값이다. menu는 다른 매장 메뉴가 섞이지 않았는지만 확인한다
    public List<OrderItem> findOrderItems(long orderSheetId, long storeId) {
        return jdbc.sql("""
                SELECT i.menu_id, i.menu_name, i.unit_price, i.quantity, i.line_amount, m.store_id
                FROM order_sheet_item i JOIN menu m ON m.id = i.menu_id
                WHERE i.order_sheet_id = :orderSheetId
                ORDER BY i.menu_id
                """)
                .param("orderSheetId", orderSheetId)
                .query((rs, rowNum) -> {
                    requireSameStore(rs.getLong("store_id"), storeId);
                    return new OrderItem(rs.getLong("menu_id"), rs.getString("menu_name"),
                            rs.getLong("unit_price"), rs.getInt("quantity"), rs.getLong("line_amount"));
                })
                .list();
    }

    // 다른 매장 메뉴가 연결됐다면 데이터가 잘못된 것이다. 일부만 빼고 보여 주지 않고 멈춘다
    private static void requireSameStore(long menuStoreId, long storeId) {
        if (menuStoreId != storeId) {
            throw new IllegalStateException("다른 매장의 메뉴가 모임에 연결돼 있습니다.");
        }
    }

    // 본인이 지금 참여 중인 모임. joinedAt은 본인의 참여 시각이다
    public record AccessibleGathering(long id, long hostMemberId, String status, int draftRevision, long timeSlotId,
                                      LocalDateTime joinedAt, LocalDateTime startsAt,
                                      LocalTime openTime, LocalTime closeTime) {
    }

    public record ValidOrderSheet(long id, int version, int visitorCount, int payerCount, long totalAmount,
                                  Long storeRequestId, Long reservationId) {
    }
}

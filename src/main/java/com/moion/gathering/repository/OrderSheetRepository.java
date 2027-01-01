package com.moion.gathering.repository;

import java.sql.Types;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

// 확정한 주문서와 품목 사본, 결제자별 금액. 한 번 저장하면 금액을 고치지 않는다
@Repository
public class OrderSheetRepository {

    private final JdbcClient jdbc;

    public OrderSheetRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insertSheet(long gatheringId, int version, long slotId, int visitorCount, int shareCount,
                            long totalAmount, LocalDateTime confirmedAt) {
        var keys = new GeneratedKeyHolder();
        int inserted = jdbc.sql("""
                INSERT INTO order_sheet
                    (gathering_id, version, time_slot_id, visitor_count, share_count, total_amount, status,
                     confirmed_at, voided_at, void_reason)
                VALUES (:g, :version, :slot, :visitors, :shares, :total, 'VALID', :t, NULL, NULL)
                """)
                .param("g", gatheringId)
                .param("version", version)
                .param("slot", slotId)
                .param("visitors", visitorCount)
                .param("shares", shareCount)
                .param("total", totalAmount)
                .param("t", confirmedAt)
                .update(keys);
        Number id = keys.getKey();
        if (inserted != 1 || id == null || id.longValue() <= 0) {
            throw new IllegalStateException("주문서를 저장하지 못했습니다. gatheringId=" + gatheringId);
        }
        return id.longValue();
    }

    public void insertItem(long orderSheetId, long menuId, String menuName, long unitPrice, int quantity,
                           long lineAmount) {
        int inserted = jdbc.sql("""
                INSERT INTO order_sheet_item (order_sheet_id, menu_id, menu_name, unit_price, quantity, line_amount)
                VALUES (:o, :menu, :name, :price, :quantity, :line)
                """)
                .param("o", orderSheetId)
                .param("menu", menuId)
                .param("name", menuName)
                .param("price", unitPrice)
                .param("quantity", quantity)
                .param("line", lineAmount)
                .update();
        requireOneRow(inserted, orderSheetId);
    }

    // 이 금액이 본인이 확인한 금액이라는 근거를 함께 연결한다. 따로 동의할 것이 없었으면 consentId는 null이다
    public void insertPayer(long orderSheetId, long memberId, int shareUnits, long amount, boolean host,
                            long confirmationId, Long consentId) {
        int inserted = jdbc.sql("""
                INSERT INTO payer_share
                    (order_sheet_id, member_id, share_units, amount, is_host,
                     amount_confirmation_id, share_exclusion_consent_id)
                VALUES (:o, :member, :units, :amount, :host, :confirmation, :consent)
                """)
                .param("o", orderSheetId)
                .param("member", memberId)
                .param("units", shareUnits)
                .param("amount", amount)
                .param("host", host)
                .param("confirmation", confirmationId)
                .param("consent", consentId, Types.BIGINT)
                .update();
        requireOneRow(inserted, orderSheetId);
    }

    // 저장된 값을 다시 더해 본다. 품목 합 = 주문서 총액 = 결제자별 금액 합이 아니면 접수하지 않는다
    // 품목과 결제자를 바로 JOIN하면 2품목 x 6명 = 12줄이 되어 합계가 부풀려진다. 각각 한 줄로 더한 뒤 합친다
    public void verifyTotals(long orderSheetId, long gatheringId, SheetTotals expected) {
        SheetTotals saved = jdbc.sql("""
                SELECT o.total_amount, o.visitor_count, o.share_count, i.item_count, i.item_sum,
                       p.payer_count, p.payer_sum, p.unit_sum, p.host_count
                FROM order_sheet o
                CROSS JOIN (
                    SELECT COUNT(*) AS item_count, COALESCE(SUM(line_amount), -1) AS item_sum
                    FROM order_sheet_item WHERE order_sheet_id = :o
                ) i
                CROSS JOIN (
                    SELECT COUNT(*) AS payer_count, COALESCE(SUM(amount), -1) AS payer_sum,
                           COALESCE(SUM(share_units), -1) AS unit_sum, COALESCE(SUM(is_host), 0) AS host_count
                    FROM payer_share WHERE order_sheet_id = :o
                ) p
                WHERE o.id = :o AND o.gathering_id = :g
                """)
                .param("o", orderSheetId)
                .param("g", gatheringId)
                .query((rs, rowNum) -> {
                    long total = rs.getLong("total_amount");
                    boolean matches = rs.getBigDecimal("item_sum").longValueExact() == total
                            && rs.getBigDecimal("payer_sum").longValueExact() == total
                            && rs.getBigDecimal("unit_sum").longValueExact() == rs.getInt("share_count")
                            && rs.getInt("host_count") == 1;
                    if (!matches) {
                        throw new IllegalStateException("주문서 금액의 합이 맞지 않습니다. orderSheetId=" + orderSheetId);
                    }
                    return new SheetTotals(total, rs.getInt("visitor_count"), rs.getInt("share_count"),
                            rs.getInt("item_count"), rs.getInt("payer_count"));
                })
                .single();
        if (!saved.equals(expected)) {
            throw new IllegalStateException("저장한 주문서가 계산과 다릅니다. orderSheetId=" + orderSheetId);
        }
    }

    private static void requireOneRow(int inserted, long orderSheetId) {
        if (inserted != 1) {
            throw new IllegalStateException("주문서 내용을 저장하지 못했습니다. orderSheetId=" + orderSheetId);
        }
    }

    public record SheetTotals(long totalAmount, int visitorCount, int shareCount, int itemCount, int payerCount) {
    }
}

package com.moion.gathering.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// 공동 장바구니의 메뉴, 수량, 금액
@Repository
public class CartRepository {

    private final JdbcClient jdbc;

    public CartRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // 메뉴의 현재 가격 x 수량의 합. 빈 장바구니는 0원이다. long 범위를 넘으면 잘못된 금액으로 이어 가지 않고 멈춘다
    public long currentTotal(long gatheringId, long storeId) {
        List<Long> lineAmounts = jdbc.sql("""
                SELECT m.store_id, m.price, c.quantity
                FROM cart_item c JOIN menu m ON m.id = c.menu_id
                WHERE c.gathering_id = :g
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> {
                    if (rs.getLong("store_id") != storeId) {
                        throw new IllegalStateException("다른 매장의 메뉴가 모임에 연결돼 있습니다.");
                    }
                    return Math.multiplyExact(rs.getLong("price"), rs.getLong("quantity"));
                })
                .list();
        long total = 0;
        for (long lineAmount : lineAmounts) {
            total = Math.addExact(total, lineAmount);
        }
        return total;
    }

    // 담긴 메뉴 번호별 수량. 모임을 잠근 뒤에 읽는다
    public Map<Long, Integer> findQuantities(long gatheringId) {
        Map<Long, Integer> quantities = new HashMap<>();
        jdbc.sql("SELECT menu_id, quantity FROM cart_item WHERE gathering_id = :g ORDER BY menu_id")
                .param("g", gatheringId)
                .query(rs -> {
                    quantities.put(rs.getLong("menu_id"), rs.getInt("quantity"));
                });
        return quantities;
    }

    // 이 트랜잭션이 끝날 때까지 메뉴의 단가와 판매 상태가 바뀌지 않게 잡아 둔다
    // FOR SHARE는 읽는 쪽끼리는 막지 않아서, 다른 모임도 같은 메뉴를 동시에 담을 수 있다
    public List<MenuRow> lockMenus(Collection<Long> menuIds) {
        return jdbc.sql("""
                SELECT id, store_id, name, price, status, is_preorderable, is_alcohol
                FROM menu
                WHERE id IN (:ids)
                ORDER BY id
                FOR SHARE
                """)
                .param("ids", menuIds)
                .query((rs, rowNum) -> new MenuRow(
                        rs.getLong("id"),
                        rs.getLong("store_id"),
                        rs.getString("name"),
                        rs.getLong("price"),
                        rs.getString("status"),
                        rs.getBoolean("is_preorderable"),
                        rs.getBoolean("is_alcohol")))
                .list();
    }

    // 담긴 메뉴의 단가를 번호 순서로 잡아 둔 다음 합계를 구한다. 담긴 메뉴가 없으면 잡을 것도 없고 0원이다
    // 판매가 중지된 메뉴도 이미 담겼으면 합계에 넣는다. 잘못된 메뉴가 있으면 그 줄만 빼지 않고 멈춘다
    public long lockAndReadCurrentTotal(long gatheringId, long storeId) {
        Set<Long> menuIds = new TreeSet<>(findQuantities(gatheringId).keySet());
        if (menuIds.isEmpty()) {
            return 0;
        }
        List<MenuRow> menus = lockMenus(menuIds);
        for (MenuRow menu : menus) {
            if (menu.storeId() != storeId || menu.price() < 0) {
                throw new IllegalStateException("장바구니에 잘못된 메뉴가 있습니다. menuId=" + menu.id());
            }
        }
        if (menus.size() != menuIds.size()) {
            throw new IllegalStateException("장바구니에 없는 메뉴가 있습니다. gatheringId=" + gatheringId);
        }
        return currentTotal(gatheringId, storeId);
    }

    public void insertItem(long gatheringId, long menuId, int quantity, long memberId, LocalDateTime now) {
        int inserted = jdbc.sql("""
                INSERT INTO cart_item (gathering_id, menu_id, quantity, updated_by, updated_at)
                VALUES (:g, :menu, :quantity, :me, :now)
                """)
                .param("g", gatheringId)
                .param("menu", menuId)
                .param("quantity", quantity)
                .param("me", memberId)
                .param("now", now)
                .update();
        requireOneRow(inserted, gatheringId, menuId);
    }

    // 기존 수량에 더하지 않고 최종 수량으로 바꾼다
    public void updateQuantity(long gatheringId, long menuId, int quantity, long memberId, LocalDateTime now) {
        int updated = jdbc.sql("""
                UPDATE cart_item SET quantity = :quantity, updated_by = :me, updated_at = :now
                WHERE gathering_id = :g AND menu_id = :menu
                """)
                .param("quantity", quantity)
                .param("me", memberId)
                .param("now", now)
                .param("g", gatheringId)
                .param("menu", menuId)
                .update();
        requireOneRow(updated, gatheringId, menuId);
    }

    // 이 모임이 담은 한 줄만 지운다. 모임 번호가 빠지면 다른 모임이 담은 같은 메뉴까지 지워진다
    public void deleteItem(long gatheringId, long menuId) {
        int deleted = jdbc.sql("DELETE FROM cart_item WHERE gathering_id = :g AND menu_id = :menu")
                .param("g", gatheringId)
                .param("menu", menuId)
                .update();
        requireOneRow(deleted, gatheringId, menuId);
    }

    private static void requireOneRow(int changed, long gatheringId, long menuId) {
        if (changed != 1) {
            throw new IllegalStateException("장바구니를 저장하지 못했습니다. gatheringId=" + gatheringId
                    + ", menuId=" + menuId);
        }
    }

    public record MenuRow(long id, long storeId, String name, long price, String status, boolean preorderable,
                          boolean alcohol) {

        // 모임 상세의 메뉴 목록과 같은 조건이다: 판매 중이고 선주문할 수 있으며 주류가 아니다
        public boolean isOrderable() {
            return "ON_SALE".equals(status) && preorderable && !alcohol;
        }
    }
}

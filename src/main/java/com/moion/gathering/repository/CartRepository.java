package com.moion.gathering.repository;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// 공동 장바구니의 금액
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
}

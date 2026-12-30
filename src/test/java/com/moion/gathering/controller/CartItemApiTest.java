package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// 요청 한 건씩의 판정과 저장 결과. 동시 요청과 롤백은 CartItemConcurrencyTest에서 본다
class CartItemApiTest extends CartItemTestSupport {

    @Test
    @DisplayName("CSRF 토큰이 없거나 틀리면 403이 먼저이고, 토큰이 맞아도 로그인하지 않았거나 탈퇴한 회원은 401이다")
    void requiresCsrfThenLogin() {
        User host = user("cart-auth-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        String before = fullState(gathering);
        String path = cartPath(gathering, meat);

        assertError(host.browser().putWithToken(path, body(6, 1), null), 403, "CSRF_INVALID");
        assertError(host.browser().putWithToken(path, body(6, 1), "wrong"), 403, "CSRF_INVALID");
        BrowserSession anonymous = newSession();
        assertError(anonymous.putWithToken(path, body(6, 1), null), 403, "CSRF_INVALID");
        assertError(put(anonymous, gathering, meat, 6, 1), 401, "AUTH_REQUIRED");
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", host.id());
        assertError(put(host, gathering, meat, 6, 1), 401, "AUTH_REQUIRED");

        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 모임·무관한 계정·나간 회원·내보낸 회원·다른 매장·종료 모임은 메뉴나 버전이 틀려도 모두 같은 404다")
    void hidesGatheringFromOthers() {
        User host = user("cart-hide-host");
        User stranger = user("cart-hide-stranger");
        User guest = user("cart-hide-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long meat = meat(20_000);
        join(guest, invite.token());

        Result missing = put(host, Long.MAX_VALUE, meat, 6, 2);
        assertError(missing, 404, "GATHERING_NOT_FOUND");
        assertSameNotFound(missing, put(stranger, gathering, meat, 6, 2));
        assertSameNotFound(missing, put(stranger, gathering, Long.MAX_VALUE, 6, 99));

        rows.leave(gathering, guest.id(), "LEFT");
        assertSameNotFound(missing, put(guest, gathering, meat, 6, 2));
        rows.leave(gathering, guest.id(), "KICKED");
        assertSameNotFound(missing, put(guest, gathering, meat, 6, 2));

        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", slots.otherStore(), slot);
        assertSameNotFound(missing, put(host, gathering, meat, 6, 2));
        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", configuredStoreId, slot);

        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertSameNotFound(missing, put(host, gathering, meat, 6, 2));
        assertThat(cart(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(2);
    }

    @Test
    @DisplayName("메뉴를 확정한 모임은 버전이 틀려도 편집 종료 409이고, 편집으로 돌아오면 닫힌 링크와 상관없이 담을 수 있다")
    void rejectsLockedGathering() {
        User host = user("cart-lock-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        rows.lock(gathering);
        String before = fullState(gathering);

        assertError(put(host, gathering, meat, 6, 1), 409, "GATHERING_NOT_EDITABLE");
        assertError(put(host, gathering, meat, 6, 99), 409, "GATHERING_NOT_EDITABLE");
        assertThat(fullState(gathering)).isEqualTo(before);

        // 참여 마감이 지났고 회차가 만석이어도 장바구니는 막지 않는다. 요청 가능 조건은 수락 요청 때 본다
        rows.reopen(gathering);
        at(DAY.atTime(18, 0));
        jdbcTemplate.update("UPDATE time_slot SET secured_count = capacity WHERE id = ?", slot);
        assertThat(put(host, gathering, meat, 6, 1).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("경로 번호와 본문이 형식에 맞지 않으면 400과 틀린 필드를 알려 주고 저장하지 않는다")
    void rejectsInvalidInput() {
        User host = user("cart-input-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        String before = fullState(gathering);

        for (String id : List.of("0", "-1", "+1", "01", "1.0", "abc", "9223372036854775808")) {
            assertInvalid(send(host, cartPath(id, meat), body(6, 1)), "gatheringId");
            assertInvalid(send(host, cartPath(gathering, id), body(6, 1)), "menuId");
        }
        String path = cartPath(gathering, meat);
        assertInvalid(send(host, path, body(0, 1)), "quantity");
        assertInvalid(send(host, path, "{\"quantity\":\"6\",\"draftRevision\":1}"), "quantity");
        assertInvalid(send(host, path, "{\"quantity\":6.0,\"draftRevision\":1}"), "quantity");
        assertInvalid(send(host, path, "{\"quantity\":6}"), "draftRevision");
        assertInvalid(send(host, path, "{\"quantity\":6,\"draftRevision\":1,\"memberId\":1}"), "memberId");
        assertInvalid(send(host, path, "{\"quantity\":6,\"draftRevision\":1,\"unitPrice\":1}"), "unitPrice");
        for (String broken : List.of("", "{\"quantity\":")) {
            Result result = send(host, path, broken);
            assertThat(result.status()).isEqualTo(400);
            assertThat(result.code()).isEqualTo("INVALID_INPUT");
        }

        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 메뉴와 다른 매장 메뉴는 404, 주류·판매 중지·선주문 제외는 422이고, 담아 둔 수량을 그대로 보내도 같다")
    void rejectsMenusThatCannotBeOrdered() {
        User host = user("cart-menu-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        assertThat(put(host, gathering, meat, 5, 1).status()).isEqualTo(200);
        long other = rows.menu(slots.otherStore(), "다른 매장 메뉴", 5_000);
        long alcohol = rows.menu(configuredStoreId, "소주", 5_000, false, true, "ON_SALE");
        long soldOut = rows.menu(configuredStoreId, "품절 메뉴", 5_000, true, false, "SOLD_OUT");
        long onSite = rows.menu(configuredStoreId, "현장 주문 메뉴", 5_000, false, false, "ON_SALE");
        String before = fullState(gathering);

        assertError(put(host, gathering, Long.MAX_VALUE, 1, 2), 404, "MENU_NOT_FOUND");
        assertError(put(host, gathering, other, 1, 2), 404, "MENU_NOT_FOUND");
        assertError(put(host, gathering, alcohol, 1, 2), 422, "MENU_NOT_PREORDERABLE");
        assertError(put(host, gathering, soldOut, 1, 2), 422, "MENU_NOT_PREORDERABLE");
        assertError(put(host, gathering, onSite, 1, 2), 422, "MENU_NOT_PREORDERABLE");
        jdbcTemplate.update("UPDATE menu SET status = 'SOLD_OUT' WHERE id = ?", meat);
        assertError(put(host, gathering, meat, 5, 2), 422, "MENU_NOT_PREORDERABLE");

        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("예약자가 담은 메뉴를 참여자가 5개에서 6개로 바꾸면 한 줄에 6개만 남고, 다른 메뉴와 다른 모임은 그대로다")
    void replacesQuantityOnSharedLine() {
        User host = user("cart-edit-host");
        User guest = user("cart-edit-guest");
        User otherHost = user("cart-edit-other");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long otherGathering = create(otherHost, slot).gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        long side = rows.menu(configuredStoreId, "찌개", 10_000);
        rows.cart(otherGathering, meat, 3, otherHost.id());
        String other = fullState(otherGathering);
        String untouched = gatherings.untouchedCounts();
        Object link = gatherings.link(gathering);

        Result added = put(host, gathering, meat, 5, 2);
        assertThat(added.status()).isEqualTo(200);
        assertThat(added.cacheControl()).contains("no-store");
        assertThat(added.body().path("message").asString()).isEqualTo("장바구니 수량을 저장했습니다.");
        assertThat(put(host, gathering, side, 1, 3).status()).isEqualTo(200);
        Object lineId = line(gathering, meat).get("id");

        at(DAY.atTime(16, 30));
        Result changed = put(guest, gathering, meat, 6, 4);

        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("data").toString()).isEqualTo("{\"gatheringId\":" + gathering
                + ",\"menuId\":" + meat
                + ",\"quantity\":6,\"unitPrice\":20000,\"totalAmount\":130000,\"draftRevision\":5}");
        assertThat(cart(gathering)).hasSize(2);
        assertThat(line(gathering, meat)).containsEntry("id", lineId).containsEntry("quantity", 6)
                .containsEntry("updated_by", guest.id()).containsEntry("updated_at", DAY.atTime(16, 30));
        assertThat(line(gathering, side)).containsEntry("quantity", 1)
                .containsEntry("updated_by", host.id()).containsEntry("updated_at", DAY.atTime(16, 0));
        assertThat(revision(gathering)).isEqualTo(5);
        // 주문서 버전, 초대 링크, 좌석, 알림은 장바구니 편집과 무관하다
        assertThat(gatherings.gathering(gathering)).containsEntry("next_version", 1)
                .containsEntry("status", "EDITING");
        assertThat(gatherings.link(gathering)).isEqualTo(link);
        assertThat(gatherings.untouchedCounts()).isEqualTo(untouched);
        assertThat(fullState(otherGathering)).isEqualTo(other);
    }

    @Test
    @DisplayName("같은 수량을 최신 버전으로 다시 보내면 200이고 그대로다. 이미 반영된 수량이라도 옛 버전이면 409다")
    void keepsEverythingForSameQuantity() {
        User host = user("cart-same-host");
        User guest = user("cart-same-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        Result first = put(host, gathering, meat, 6, 2);
        String saved = fullState(gathering);

        at(DAY.atTime(16, 30));
        Result repeated = put(guest, gathering, meat, 6, 3);
        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.body().path("data")).isEqualTo(first.body().path("data"));
        Result stale = put(host, gathering, meat, 6, 2);
        assertError(stale, 409, "DRAFT_REVISION_MISMATCH");
        assertThat(stale.body().path("message").asString())
                .isEqualTo("주문 내용이 바뀌었습니다. 최신 내용을 확인해 주세요.");
        assertError(put(host, gathering, meat, 6, 4), 409, "DRAFT_REVISION_MISMATCH");

        assertThat(fullState(gathering)).isEqualTo(saved);
    }

    @Test
    @DisplayName("3명이 60,000원에서 1원이 늘면 예약자만, 60,002원에서 1원이 늘면 금액이 줄어든 예약자까지 다시 확인한다")
    void requiresReconfirmOnlyForChangedAmount() {
        User host = user("cart-share-host");
        User second = user("cart-share-2");
        User third = user("cart-share-3");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(second, invite.token());
        join(third, invite.token());
        long meat = meat(20_000);
        long won = rows.menu(configuredStoreId, "검산 메뉴", 1);

        put(host, gathering, meat, 3, 3);
        assertThat(standards(gathering, host, second, third)).containsExactly(4, 4, 4);
        confirm(gathering, host.id(), 4, 20_000);
        confirm(gathering, second.id(), 4, 20_000);
        String evidence = evidence(gathering);

        // 20,000원씩 -> 20,001·20,000·20,000원
        put(second, gathering, won, 1, 4);
        assertThat(standards(gathering, host, second, third)).containsExactly(5, 4, 4);
        // 60,002원: 20,002·20,000·20,000원
        put(second, gathering, won, 2, 5);
        assertThat(standards(gathering, host, second, third)).containsExactly(6, 4, 4);
        // 60,003원: 20,001원씩. 예약자는 1원 줄었다
        assertThat(put(second, gathering, won, 3, 6).body().path("data").path("totalAmount").asLong())
                .isEqualTo(60_003);
        assertThat(standards(gathering, host, second, third)).containsExactly(7, 7, 7);
        // 예전 확인과 동의는 지우거나 고치지 않는다
        assertThat(evidence(gathering)).isEqualTo(evidence);
    }

    @Test
    @DisplayName("수량은 2,147,483,647까지 담을 수 있고, 합계가 표현할 수 있는 금액을 넘으면 400이다")
    void rejectsTotalBeyondRange() {
        User host = user("cart-range-host");
        long gathering = create(host, slot).gatheringId();
        long won = rows.menu(configuredStoreId, "검산 메뉴", 1);
        long huge = rows.menu(configuredStoreId, "범위 검산 메뉴", Long.MAX_VALUE - Integer.MAX_VALUE);
        assertThat(put(host, gathering, won, Integer.MAX_VALUE, 1).status()).isEqualTo(200);

        // 합계가 정확히 최댓값이면 담기고, 하나 더하면 넘는다
        Result max = put(host, gathering, huge, 1, 2);
        assertThat(max.status()).isEqualTo(200);
        assertThat(max.body().path("data").path("totalAmount").asLong()).isEqualTo(Long.MAX_VALUE);
        String before = fullState(gathering);
        assertInvalid(put(host, gathering, huge, 2, 3), "quantity");
        long one = rows.menu(configuredStoreId, "1원 메뉴", 1);
        assertInvalid(put(host, gathering, one, 1, 3), "quantity");
        assertThat(fullState(gathering)).isEqualTo(before);

        // 저장된 합계가 이미 범위를 넘었다면 입력 잘못이 아니라 데이터 오류다
        jdbcTemplate.update("UPDATE menu SET price = ? WHERE id = ?", Long.MAX_VALUE, huge);
        assertError(put(host, gathering, one, 1, 3), 500, "INTERNAL_ERROR");
        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("다른 참여자의 회차가 모임과 다르거나 다른 매장 메뉴가 담겨 있으면 일부만 계산하지 않고 500이다")
    void stopsOnBrokenData() {
        User host = user("cart-broken-host");
        User guest = user("cart-broken-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);

        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ? AND member_id = ?",
                gathering, guest.id());
        assertError(put(host, gathering, meat, 6, 2), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("UPDATE participant SET active_slot_id = time_slot_id WHERE gathering_id = ?", gathering);

        long otherMenu = rows.menu(slots.otherStore(), "다른 매장 메뉴", 5_000);
        rows.cart(gathering, otherMenu, 1, host.id());
        assertError(put(host, gathering, meat, 6, 2), 500, "INTERNAL_ERROR");
        assertError(put(host, gathering, otherMenu, 2, 2), 500, "INTERNAL_ERROR");

        assertThat(cart(gathering)).hasSize(1);
        assertThat(revision(gathering)).isEqualTo(2);
    }

    private List<Integer> standards(long gatheringId, User... users) {
        return List.of(users).stream().map(user -> reconfirmFrom(gatheringId, user.id())).toList();
    }

    private static Result send(User user, String path, String json) {
        return user.browser().putWithToken(path, json, user.browser().csrfToken());
    }

    private static void assertSameNotFound(Result expected, Result actual) {
        assertError(actual, 404, "GATHERING_NOT_FOUND");
        assertThat(actual.body().path("message")).isEqualTo(expected.body().path("message"));
    }

    private static void assertInvalid(Result result, String field) {
        assertThat(result.status()).isEqualTo(400);
        assertThat(result.code()).isEqualTo("INVALID_INPUT");
        assertThat(result.body().path("errors")).hasSize(1);
        assertThat(result.body().path("errors").path(0).path("field").asString()).isEqualTo(field);
    }
}

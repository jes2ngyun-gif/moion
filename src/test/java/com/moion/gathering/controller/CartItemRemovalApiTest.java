package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// 메뉴 빼기 요청 한 건씩의 판정과 저장 결과. 동시 요청과 롤백은 CartItemConcurrencyTest에서 본다
class CartItemRemovalApiTest extends CartItemTestSupport {

    private static final String FORM = "application/x-www-form-urlencoded";

    @Test
    @DisplayName("CSRF 토큰이 없거나 틀리면 403이 먼저이고, 토큰이 맞아도 로그인하지 않았거나 탈퇴한 회원은 401이다")
    void requiresCsrfThenLogin() {
        User host = user("remove-auth-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 1);
        String before = fullState(gathering);
        String path = cartPath(gathering, meat) + "?draftRevision=2";

        assertError(host.browser().deleteWithToken(path, null), 403, "CSRF_INVALID");
        assertError(host.browser().deleteWithToken(path, "wrong"), 403, "CSRF_INVALID");
        BrowserSession anonymous = newSession();
        assertError(anonymous.deleteWithToken(path, null), 403, "CSRF_INVALID");
        assertError(remove(anonymous, gathering, meat, 2), 401, "AUTH_REQUIRED");
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", host.id());
        assertError(remove(host, gathering, meat, 2), 401, "AUTH_REQUIRED");

        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 모임·무관한 계정·나간 회원·종료 모임은 모두 같은 404이고, 메뉴를 확정한 모임은 버전이 틀려도 409다")
    void hidesGatheringFromOthersAndRejectsLocked() {
        User host = user("remove-hide-host");
        User stranger = user("remove-hide-stranger");
        User guest = user("remove-hide-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long meat = meat(20_000);
        join(guest, invite.token());
        put(host, gathering, meat, 5, 2);

        Result missing = remove(host, Long.MAX_VALUE, meat, 3);
        assertError(missing, 404, "GATHERING_NOT_FOUND");
        assertSameNotFound(missing, remove(stranger, gathering, meat, 3));
        assertSameNotFound(missing, remove(stranger, gathering, Long.MAX_VALUE, 99));
        rows.leave(gathering, guest.id(), "LEFT");
        assertSameNotFound(missing, remove(guest, gathering, meat, 3));

        jdbcTemplate.update("UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", gathering);
        assertError(remove(host, gathering, meat, 3), 409, "GATHERING_NOT_EDITABLE");
        assertError(remove(host, gathering, meat, 99), 409, "GATHERING_NOT_EDITABLE");
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertSameNotFound(missing, remove(host, gathering, meat, 3));

        assertThat(line(gathering, meat)).containsEntry("quantity", 5);
        assertThat(revision(gathering)).isEqualTo(3);
    }

    @Test
    @DisplayName("경로 번호나 주소의 버전이 없거나 비었거나 두 번이거나 형식에 맞지 않으면 400과 틀린 이름을 알려 주고 지우지 않는다")
    void rejectsInvalidInput() {
        User host = user("remove-input-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 1);
        String before = fullState(gathering);

        for (String id : List.of("0", "-1", "01", "abc", "9223372036854775808")) {
            assertInvalid(send(host, cartPath(id, meat) + "?draftRevision=2"), "gatheringId");
            assertInvalid(send(host, cartPath(gathering, id) + "?draftRevision=2"), "menuId");
        }
        for (String query : List.of("", "?", "?draftRevision", "?draftRevision=", "?draftRevision=0",
                "?draftRevision=2.0", "?draftRevision=2147483648", "?draftRevision=2&draftRevision=2",
                "?draftRevision=2&%64raftRevision=2", "?draftRevision=%2532")) {
            assertInvalid(send(host, cartPath(gathering, meat) + query), "draftRevision");
        }

        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("버전은 주소에서만 읽는다. 폼이나 JSON 본문의 버전은 주소의 버전을 대신하거나 덮어쓰지 못한다")
    void readsRevisionOnlyFromUrl() {
        User host = user("remove-body-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 1);
        String before = fullState(gathering);
        String path = cartPath(gathering, meat);

        // 주소에는 없고 본문에만 최신 버전
        assertInvalid(host.browser().deleteWithBody(path, "draftRevision=2", FORM), "draftRevision");
        assertInvalid(host.browser().deleteWithBody(path, "{\"draftRevision\":2}", "application/json"),
                "draftRevision");
        // 주소는 옛 버전, 본문은 최신 버전
        assertError(host.browser().deleteWithBody(path + "?draftRevision=1", "draftRevision=2", FORM),
                409, "DRAFT_REVISION_MISMATCH");
        assertThat(fullState(gathering)).isEqualTo(before);

        // 주소는 최신 버전, 본문은 틀린 버전
        Result removed = host.browser().deleteWithBody(path + "?draftRevision=2", "draftRevision=99", FORM);
        assertThat(removed.status()).isEqualTo(200);
        assertThat(removed.body().path("data").path("draftRevision").asInt()).isEqualTo(3);
        assertThat(cart(gathering)).isEmpty();
    }

    @Test
    @DisplayName("예약자가 담은 메뉴를 참여자가 빼면 그 한 줄만 없어지고, 다른 메뉴와 다른 모임의 같은 메뉴는 그대로다")
    void removesOneSharedLine() {
        User host = user("remove-line-host");
        User guest = user("remove-line-guest");
        User otherHost = user("remove-line-other");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long otherGathering = create(otherHost, slot).gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        long side = rows.menu(configuredStoreId, "찌개", 10_000);
        rows.cart(otherGathering, meat, 3, otherHost.id());
        put(host, gathering, meat, 3, 2);
        put(host, gathering, side, 2, 3);
        Object sideLine = line(gathering, side);
        String other = fullState(otherGathering);
        String untouched = gatherings.untouchedCounts();
        Object link = gatherings.link(gathering);

        Result removed = remove(guest, gathering, meat, 4);

        assertThat(removed.status()).isEqualTo(200);
        assertThat(removed.cacheControl()).contains("no-store");
        assertThat(removed.body().path("message").asString()).isEqualTo("장바구니에서 메뉴를 뺐습니다.");
        assertThat(removed.body().path("data").toString()).isEqualTo("{\"gatheringId\":" + gathering
                + ",\"removedMenuId\":" + meat + ",\"totalAmount\":20000,\"draftRevision\":5}");
        assertThat(cart(gathering)).hasSize(1);
        assertThat(line(gathering, side)).isEqualTo(sideLine);
        assertThat(revision(gathering)).isEqualTo(5);
        // 주문서 버전, 초대 링크, 좌석, 알림은 장바구니 편집과 무관하다
        assertThat(gatherings.gathering(gathering)).containsEntry("next_version", 1);
        assertThat(gatherings.link(gathering)).isEqualTo(link);
        assertThat(gatherings.untouchedCounts()).isEqualTo(untouched);
        assertThat(fullState(otherGathering)).isEqualTo(other);
    }

    @Test
    @DisplayName("담은 뒤 판매가 중지되거나 선주문에서 빠지거나 주류로 바뀐 메뉴도 뺄 수 있다")
    void removesMenusThatCanNoLongerBeOrdered() {
        User host = user("remove-sold-host");
        long gathering = create(host, slot).gatheringId();
        long soldOut = rows.menu(configuredStoreId, "품절 메뉴", 5_000);
        long onSite = rows.menu(configuredStoreId, "현장 주문 메뉴", 5_000);
        long alcohol = rows.menu(configuredStoreId, "소주", 5_000);
        put(host, gathering, soldOut, 1, 1);
        put(host, gathering, onSite, 1, 2);
        put(host, gathering, alcohol, 1, 3);
        jdbcTemplate.update("UPDATE menu SET status = 'SOLD_OUT' WHERE id = ?", soldOut);
        jdbcTemplate.update("UPDATE menu SET is_preorderable = FALSE WHERE id = ?", onSite);
        jdbcTemplate.update("UPDATE menu SET is_preorderable = FALSE, is_alcohol = TRUE WHERE id = ?", alcohol);

        assertThat(remove(host, gathering, soldOut, 4).status()).isEqualTo(200);
        assertThat(remove(host, gathering, onSite, 5).status()).isEqualTo(200);
        Result last = remove(host, gathering, alcohol, 6);

        assertThat(last.status()).isEqualTo(200);
        assertThat(last.body().path("data").path("totalAmount").asLong()).isZero();
        assertThat(cart(gathering)).isEmpty();
    }

    @Test
    @DisplayName("마지막 메뉴를 빼면 0원이고 편집은 계속된다. 응답을 놓쳐 옛 버전으로 다시 보내면 409, 최신 버전이면 200이고 그대로다")
    void keepsEditingAfterLastItem() {
        User host = user("remove-last-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 1);
        String untouched = gatherings.untouchedCounts();

        Result first = remove(host, gathering, meat, 2);
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.body().path("data").path("totalAmount").asLong()).isZero();
        assertThat(gatherings.gathering(gathering)).containsEntry("status", "EDITING")
                .containsEntry("draft_revision", 3);
        assertThat(gatherings.untouchedCounts()).isEqualTo(untouched);
        String saved = fullState(gathering);

        assertError(remove(host, gathering, meat, 2), 409, "DRAFT_REVISION_MISMATCH");
        Result repeated = remove(host, gathering, meat, 3);
        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.body().path("data")).isEqualTo(first.body().path("data"));
        assertThat(fullState(gathering)).isEqualTo(saved);

        assertThat(put(host, gathering, meat, 1, 3).status()).isEqualTo(200);
        assertThat(revision(gathering)).isEqualTo(4);
    }

    @Test
    @DisplayName("담겨 있지 않은 번호는 다른 매장 메뉴든 없는 메뉴든 똑같이 200이고, 버전이 그대로라 이어지는 편집도 성공한다")
    void keepsEverythingForMissingItem() {
        User host = user("remove-none-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        long otherMenu = rows.menu(slots.otherStore(), "다른 매장 메뉴", 5_000);
        put(host, gathering, meat, 5, 1);
        String saved = fullState(gathering);

        for (long menuId : List.of(otherMenu, Long.MAX_VALUE)) {
            Result result = remove(host, gathering, menuId, 2);
            assertThat(result.status()).isEqualTo(200);
            assertThat(result.body().path("data").toString()).isEqualTo("{\"gatheringId\":" + gathering
                    + ",\"removedMenuId\":" + menuId + ",\"totalAmount\":100000,\"draftRevision\":2}");
        }
        assertThat(fullState(gathering)).isEqualTo(saved);

        assertThat(remove(host, gathering, meat, 2).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("3명이 60,001원에서 1원 메뉴를 빼면 20,001원에서 20,000원이 된 예약자만 다시 확인하고, 예전 확인은 지우지 않는다")
    void requiresReconfirmOnlyForChangedAmount() {
        User host = user("remove-share-host");
        User second = user("remove-share-2");
        User third = user("remove-share-3");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(second, invite.token());
        join(third, invite.token());
        long meat = meat(20_000);
        long won = rows.menu(configuredStoreId, "검산 메뉴", 1);
        put(host, gathering, won, 1, 3);
        put(host, gathering, meat, 3, 4);
        confirm(gathering, host.id(), 5, 20_001);
        confirm(gathering, second.id(), 5, 20_000);
        String evidence = evidence(gathering);

        Result removed = remove(third, gathering, won, 5);

        assertThat(removed.body().path("data").path("totalAmount").asLong()).isEqualTo(60_000);
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(6);
        assertThat(reconfirmFrom(gathering, second.id())).isEqualTo(5);
        assertThat(reconfirmFrom(gathering, third.id())).isEqualTo(5);
        assertThat(evidence(gathering)).isEqualTo(evidence);
    }

    @Test
    @DisplayName("다른 매장 메뉴가 담긴 잘못된 데이터면 그 줄을 빼는 요청도 일부만 계산하지 않고 500이다")
    void stopsOnBrokenData() {
        User host = user("remove-broken-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 1);
        long otherMenu = rows.menu(slots.otherStore(), "다른 매장 메뉴", 5_000);
        rows.cart(gathering, otherMenu, 1, host.id());
        String before = fullState(gathering);

        assertError(remove(host, gathering, meat, 2), 500, "INTERNAL_ERROR");
        assertError(remove(host, gathering, otherMenu, 2), 500, "INTERNAL_ERROR");

        assertThat(fullState(gathering)).isEqualTo(before);
    }

    private static Result send(User user, String path) {
        return user.browser().deleteWithToken(path, user.browser().csrfToken());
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

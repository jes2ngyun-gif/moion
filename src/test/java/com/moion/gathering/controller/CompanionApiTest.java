package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

// 동반인 등록 한 건씩의 판정과 저장. 매장의 1건당 최대 방문 인원은 8명이다
class CompanionApiTest extends CartItemTestSupport {

    @Test
    @DisplayName("CSRF 토큰이 없으면 403, 로그인하지 않았거나 탈퇴했으면 401, 잘못된 입력은 400이고 저장하지 않는다")
    void checksCsrfLoginAndInput() {
        User host = user("bring-auth-host");
        long gathering = create(host, slot).gatheringId();
        BrowserSession browser = host.browser();
        BrowserSession anonymous = newSession();
        String body = companionBody(1, 1);
        String before = fullState(gathering);

        assertError(browser.putWithToken(companionPath(gathering), body, null), 403, "CSRF_INVALID");
        assertError(anonymous.putWithToken(companionPath(gathering), body, null), 403, "CSRF_INVALID");
        assertError(anonymous.putWithToken(companionPath(gathering), body, anonymous.csrfToken()),
                401, "AUTH_REQUIRED");
        assertInvalid(browser.putWithToken(companionPath("01"), body, browser.csrfToken()), "gatheringId");
        assertInvalid(browser.putWithToken(companionPath(gathering),
                        body.replace("{\"shareUnits\":1}", "{\"shareUnits\":\"1\"}"), browser.csrfToken()),
                "companions[0].shareUnits");
        assertInvalid(browser.putWithToken(companionPath(gathering),
                        body.replace("{\"draftRevision\"", "{\"memberId\":1,\"draftRevision\""), browser.csrfToken()),
                "memberId");

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", host.id());
        assertError(bring(host, gathering, 1, 1), 401, "AUTH_REQUIRED");
        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 모임·무관한 계정·나간 회원·내보낸 회원·다른 매장·종료 모임은 버전이나 몫이 틀려도 모두 같은 404다")
    void hidesGatheringFromOthers() {
        User host = user("bring-hide-host");
        User guest = user("bring-hide-guest");
        User stranger = user("bring-hide-stranger");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());

        Result missing = bring(host, Long.MAX_VALUE, 2, 1);
        assertSameNotFound(missing, bring(stranger, gathering, 2, 1));
        assertSameNotFound(missing, bring(stranger, gathering, 99, 2));
        rows.leave(gathering, guest.id(), "LEFT");
        assertSameNotFound(missing, bring(guest, gathering, 2, 1));
        rows.leave(gathering, guest.id(), "KICKED");
        assertSameNotFound(missing, bring(guest, gathering, 2, 1));

        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", slots.otherStore(), slot);
        assertSameNotFound(missing, bring(host, gathering, 2, 1));
        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", configuredStoreId, slot);

        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertSameNotFound(missing, bring(host, gathering, 2, 1));
        assertThat(companions(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(2);
    }

    @Test
    @DisplayName("메뉴를 확정했으면 409, 옛 버전이면 인원이 넘어도 409, 0과 1이 아닌 몫은 422 순서로 답하고 저장하지 않는다")
    void answersInFixedOrder() {
        User host = user("bring-order-host");
        long gathering = create(host, slot).gatheringId();
        String before = fullState(gathering);

        assertError(bring(host, gathering, 2, 1, 1, 1, 1, 1, 1, 1, 1), 409, "DRAFT_REVISION_MISMATCH");
        assertError(bring(host, gathering, 2, 2), 409, "DRAFT_REVISION_MISMATCH");
        assertError(bring(host, gathering, 1, -1), 422, "INVALID_SHARE_UNITS");
        assertError(bring(host, gathering, 1, 1, 1, 1, 1, 1, 1, 1, 2), 422, "INVALID_SHARE_UNITS");
        assertError(host.browser().putWithToken(companionPath(gathering),
                        companionBody(1, 1).replace(":1}", ":4294967297}"), host.browser().csrfToken()),
                422, "INVALID_SHARE_UNITS");
        assertThat(fullState(gathering)).isEqualTo(before);

        rows.lock(gathering);
        assertError(bring(host, gathering, 99, 2), 409, "GATHERING_NOT_EDITABLE");
        assertThat(companions(gathering)).isEmpty();
    }

    @Test
    @DisplayName("가족 8명을 한 명이 예약하면 방문 8명, 결제할 사람 1명이고 9명째는 422다. 8명이 차면 초대로 들어올 수 없다")
    void registersFamilyForOneHost() {
        User host = user("bring-family-host");
        User other = user("bring-family-other");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        String before = gatherings.untouchedCounts() + "|" + slots.securedCount(slot);

        Result result = bring(host, gathering, 1, 1, 1, 1, 1, 1, 1, 1);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().path("code").asString()).isEqualTo("OK");
        assertThat(result.body().path("message").asString()).isEqualTo("동반인 구성을 저장했습니다.");
        assertThat(result.body().path("data").toString()).isEqualTo("{\"gatheringId\":" + gathering
                + ",\"memberId\":" + host.id()
                + ",\"companionCount\":7,\"myShareUnits\":8,\"visitorCount\":8,\"draftRevision\":2}");
        assertThat(companions(gathering)).hasSize(7).allSatisfy(row -> assertThat(row)
                .containsEntry("participant_id", participation(gathering, host.id()).get("id"))
                .containsEntry("share_units", 1));
        assertThat(gatherings.untouchedCounts() + "|" + slots.securedCount(slot)).isEqualTo(before);

        JsonNode detail = host.browser().get("/api/gatherings/" + gathering).body().path("data");
        assertThat(detail.path("visitorCount").asInt()).isEqualTo(8);
        assertThat(detail.path("payerCount").asInt()).isEqualTo(1);
        assertThat(canJoin(other, invite)).isFalse();
        assertError(join(other, invite.token()), 422, "PARTY_SIZE_OUT_OF_RANGE");

        assertError(bring(host, gathering, 2, 1, 1, 1, 1, 1, 1, 1, 1), 422, "PARTY_SIZE_OUT_OF_RANGE");
        assertThat(companions(gathering)).hasSize(7);
        assertThat(revision(gathering)).isEqualTo(2);

        // 한 명을 줄이면 같은 링크로 한 자리에 들어올 수 있다
        bring(host, gathering, 2, 1, 1, 1, 1, 1, 1);
        assertThat(canJoin(other, invite)).isTrue();
        assertThat(join(other, invite.token()).status()).isEqualTo(201);
    }

    @Test
    @DisplayName("16,000원 고기 8인분이면 혼자 128,000원을 확인하고, 6인분으로 줄이면 방문 8명 그대로 96,000원을 다시 확인한다")
    void confirmsWholeOrderAlone() {
        User host = user("bring-alone-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(16_000);
        bring(host, gathering, 1, 1, 1, 1, 1, 1, 1, 1);
        put(host, gathering, meat, 8, 2);

        assertShown(finalCheckData(host, gathering), 8, 128_000, 128_000, false);
        Result confirmed = confirmAmount(host, gathering, 3, 128_000, false);
        assertThat(confirmed.status()).isEqualTo(201);
        assertThat(confirmed.body().path("data").path("shareExclusionConsentId").isNull()).isTrue();
        assertThat(confirmations(gathering)).singleElement().satisfies(row ->
                assertThat(row).containsEntry("share_units", 8).containsEntry("amount", 128_000L));
        assertShown(finalCheckData(host, gathering), 8, 128_000, 128_000, true);

        put(host, gathering, meat, 6, 3);
        assertThat(line(gathering, meat)).containsEntry("quantity", 6);
        assertShown(finalCheckData(host, gathering), 8, 96_000, 96_000, false);
    }

    @Test
    @DisplayName("혼자 전부 내서 금액이 그대로여도 몫이 바뀌면 다시 확인한다. 예전 확인 기록은 남는다")
    void reconfirmsWhenOnlyUnitsChange() {
        User host = user("bring-units-host");
        long gathering = create(host, slot).gatheringId();
        put(host, gathering, meat(16_000), 8, 1);
        confirmAmount(host, gathering, 2, 128_000, false);

        assertThat(bring(host, gathering, 2, 1, 1, 1, 1, 1, 1, 1).status()).isEqualTo(200);

        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(3);
        assertShown(finalCheckData(host, gathering), 8, 128_000, 128_000, false);
        assertThat(confirmations(gathering)).hasSize(1);
        assertThat(confirmAmount(host, gathering, 3, 128_000, false).status()).isEqualTo(201);
        assertThat(confirmations(gathering)).hasSize(2);
    }

    @Test
    @DisplayName("세 가족이 동반인을 3·2·2명씩 데려오면 방문 10명이 200,000원을 80,000원·60,000원·60,000원으로 나눈다")
    void splitsByFamily() {
        jdbcTemplate.update("UPDATE store SET max_party = 10 WHERE id = ?", configuredStoreId);
        Group families = group("bring-three", 3);
        long gathering = families.gathering();
        assertThat(bring(families.get(0), gathering, 3, 1, 1, 1).status()).isEqualTo(200);
        assertThat(bring(families.get(1), gathering, 4, 1, 1).status()).isEqualTo(200);
        var firstTwo = companions(gathering);
        assertThat(bring(families.get(2), gathering, 5, 1, 1).status()).isEqualTo(200);
        put(families.get(1), gathering, meat(20_000), 10, 6);

        assertThat(companions(gathering)).hasSize(7).containsAll(firstTwo);
        long[] amounts = {80_000, 60_000, 60_000};
        for (int i = 0; i < 3; i++) {
            assertShown(finalCheckData(families.get(i), gathering), 10, 200_000, amounts[i], false);
        }
    }

    @Test
    @DisplayName("0몫도 방문 인원에 넣는다. 0몫에서 1몫으로 바꾸고 모두 빼면 바뀔 때마다 버전이 1씩 오른다")
    void countsExcludedCompanionAsVisitor() {
        Group six = group("bring-count", 6);
        User guest = six.get(2);
        long gathering = six.gathering();

        assertSaved(bring(guest, gathering, 6, 0), 1, 1, 7, 7);
        assertSaved(bring(guest, gathering, 7, 1), 1, 2, 7, 8);
        assertSaved(bring(guest, gathering, 8), 0, 1, 6, 9);
        assertThat(companions(gathering)).isEmpty();
    }

    @Test
    @DisplayName("순서만 바꾼 구성이나 이미 빈 구성은 200이고 쓰지 않는다. 이미 저장된 구성이라도 옛 버전이면 409다")
    void writesNothingForSameComposition() {
        Group two = group("bring-same", 2);
        User host = two.get(0);
        User guest = two.get(1);
        long gathering = two.gathering();
        put(host, gathering, meat(20_000), 2, 2);
        bring(host, gathering, 3, 1);
        assertThat(bring(guest, gathering, 4, 0, 1).status()).isEqualTo(200);
        String saved = fullState(gathering);

        assertSaved(bring(guest, gathering, 5, 1, 0), 2, 2, 5, 5);
        // 응답을 못 받아 같은 요청을 다시 보내면 옛 버전이라 409다
        assertError(bring(guest, gathering, 4, 0, 1), 409, "DRAFT_REVISION_MISMATCH");
        // 매장이 최대 인원을 줄인 뒤라도 바뀐 것이 없으면 막지 않는다
        jdbcTemplate.update("UPDATE store SET max_party = 4 WHERE id = ?", configuredStoreId);
        assertSaved(bring(guest, gathering, 5, 0, 1), 2, 2, 5, 5);
        assertThat(fullState(gathering)).isEqualTo(saved);

        var hosts = companions(gathering, host);
        assertSaved(bring(guest, gathering, 5), 0, 1, 3, 6);
        String emptied = fullState(gathering);
        assertSaved(bring(guest, gathering, 6), 0, 1, 3, 6);
        assertThat(fullState(gathering)).isEqualTo(emptied);
        assertThat(companions(gathering)).isEqualTo(hosts);
    }

    @Test
    @DisplayName("120,000원에서 C의 동반인 3명 중 2명을 분담에서 빼면 C는 40,000원, 나머지 4명은 20,000원에 새로 동의해야 한다")
    void asksConsentFromMembersWhoPayMore() {
        Group five = group("bring-exclude", 5);
        User withFamily = five.get(2);
        long gathering = five.gathering();
        put(five.get(0), gathering, meat(20_000), 6, 5);
        bring(withFamily, gathering, 6, 1, 1, 1);
        for (User user : five.users()) {
            assertThat(confirmAmount(user, gathering, 7, user == withFamily ? 60_000 : 15_000, false).status())
                    .isEqualTo(201);
        }

        assertSaved(bring(withFamily, gathering, 7, 1, 0, 0), 3, 2, 8, 8);

        for (User user : five.users()) {
            boolean family = user == withFamily;
            JsonNode data = finalCheckData(user, gathering);
            assertShown(data, 8, 120_000, family ? 40_000 : 20_000, false);
            assertThat(data.path("exclusionConsent").isNull()).isEqualTo(family);
            if (!family) {
                assertThat(data.path("exclusionConsent").toString()).isEqualTo(
                        "{\"beforeAmount\":15000,\"afterAmount\":20000,\"reason\":\"동반인 2명 분담 제외\"}");
                assertError(confirmAmount(user, gathering, 8, 20_000, false), 422, "CONSENT_REQUIRED");
            }
            // 바뀐 것이 있는 사람은 차례로 다시 확인한다. 확인은 다른 사람의 상태를 바꾸지 않는다
            assertThat(confirmAmount(user, gathering, 8, family ? 40_000 : 20_000, !family).status()).isEqualTo(201);
        }
        assertThat(confirmations(gathering)).hasSize(10);
        assertThat(consents(gathering)).hasSize(4);
    }

    @Test
    @DisplayName("0몫 2명을 뺐다가 다시 넣으면, 뺀 동안에는 확인이 유지되고 다시 넣은 뒤에는 옛 동의를 쓰지 않는다")
    void dropsOldConsentWhenExclusionReturns() {
        Group three = group("bring-return", 3);
        User host = three.get(0);
        User guest = three.get(1);
        long gathering = three.gathering();
        put(host, gathering, meat(20_000), 3, 3);
        bring(host, gathering, 4, 0, 0);
        Result first = confirmAmount(guest, gathering, 5, 20_000, true);
        assertThat(first.body().path("data").path("shareExclusionConsentId").isNull()).isFalse();

        bring(host, gathering, 5);
        assertThat(reconfirmFrom(gathering, guest.id())).isEqualTo(5);
        assertThat(confirmed(guest, gathering)).isTrue();
        Result kept = confirmAmount(guest, gathering, 6, 20_000, false);
        assertThat(kept.status()).isEqualTo(200);
        assertThat(confirmationId(kept)).isEqualTo(confirmationId(first));
        assertThat(kept.body().path("data").path("shareExclusionConsentId").isNull()).isTrue();

        bring(host, gathering, 6, 0, 0);
        assertThat(reconfirmFrom(gathering, guest.id())).isEqualTo(7);
        assertThat(confirmed(guest, gathering)).isFalse();
        assertError(confirmAmount(guest, gathering, 7, 20_000, false), 422, "CONSENT_REQUIRED");
        Result second = confirmAmount(guest, gathering, 7, 20_000, true);
        assertThat(second.status()).isEqualTo(201);
        assertThat(confirmationId(second)).isNotEqualTo(confirmationId(first));
    }

    @Test
    @DisplayName("예약자와 일반 참여자 모두 빈 장바구니에서도 자기 동반인 수를 보고, 0몫이 몇 명인지 계산할 수 있다")
    void showsMyCompanionCount() {
        Group two = group("bring-mine", 2);
        User host = two.get(0);
        User guest = two.get(1);
        long gathering = two.gathering();
        for (User me : two.users()) {
            User other = me == host ? guest : host;
            assertMine(me, gathering, 0, 1, 0);
            bring(me, gathering, revision(gathering), 1, 1, 1);
            assertMine(me, gathering, 3, 4, 0);
            bring(me, gathering, revision(gathering), 0, 0);
            assertMine(me, gathering, 2, 1, 2);
            bring(me, gathering, revision(gathering), 1, 0, 0);
            assertMine(me, gathering, 3, 2, 2);
            assertMine(other, gathering, 0, 1, 0);
            bring(me, gathering, revision(gathering));
        }

        // 서로 다른 수를 등록해도 각자 자기 것만 받는다. 명단은 예약자에게만 있다
        bring(host, gathering, revision(gathering), 1);
        bring(guest, gathering, revision(gathering), 0, 0, 0);
        JsonNode hosts = finalCheckData(host, gathering);
        assertThat(hosts.path("myCompanionCount").asInt()).isEqualTo(1);
        assertThat(hosts.path("participants").get(0).path("companionCount").asInt()).isEqualTo(1);
        assertThat(hosts.path("participants").get(1).path("companionCount").asInt()).isEqualTo(3);
        JsonNode guests = finalCheckData(guest, gathering);
        assertThat(guests.path("myCompanionCount").asInt()).isEqualTo(3);
        assertThat(guests.has("participants")).isFalse();
        assertThat(guests.has("ineligibleMemberIds")).isFalse();
    }

    @Test
    @DisplayName("두 기기 중 늦은 쪽은 409이고, 다시 조회해 지금 구성을 불러온 뒤 고칠 수 있다")
    void restoresCompositionAfterConflict() {
        Group two = group("bring-device", 2);
        User guest = two.get(1);
        long gathering = two.gathering();
        BrowserSession tablet = secondBrowser(guest);
        at(DAY.atTime(16, 0));
        assertThat(bring(guest, gathering, 2, 1, 0, 0).status()).isEqualTo(200);
        String saved = fullState(gathering);

        assertError(bring(tablet, gathering, 2, 1), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(fullState(gathering)).isEqualTo(saved);

        JsonNode now = tablet.get("/api/gatherings/" + gathering + "/final-check").body().path("data");
        int[] restored = new int[now.path("myCompanionCount").asInt()];
        Arrays.fill(restored, 0, now.path("myShareUnits").asInt() - 1, 1);
        assertThat(restored).containsExactly(1, 0, 0);
        assertSaved(bring(tablet, gathering, now.path("draftRevision").asInt(), restored), 3, 2, 5, 3);
        assertThat(fullState(gathering)).isEqualTo(saved);
        assertSaved(bring(tablet, gathering, 3, 1, 0), 2, 2, 4, 4);
    }

    @Test
    @DisplayName("참여 마감이 지났고 회차가 만석이어도 등록할 수 있고, 담은 뒤 판매가 중지된 메뉴도 합계에 넣는다")
    void doesNotCheckRequestConditions() {
        Group two = group("bring-late", 2);
        long gathering = two.gathering();
        long meat = meat(20_000);
        put(two.get(0), gathering, meat, 3, 2);
        jdbcTemplate.update("UPDATE menu SET status = 'SOLD_OUT' WHERE id = ?", meat);
        jdbcTemplate.update("UPDATE time_slot SET secured_count = capacity WHERE id = ?", slot);
        at(DAY.atTime(18, 0));

        assertThat(bring(two.get(1), gathering, 3, 1).status()).isEqualTo(200);

        assertShown(finalCheckData(two.get(1), gathering), 3, 60_000, 40_000, false);
        assertThat(reconfirmFrom(gathering, two.get(0).id())).isEqualTo(4);
    }

    @Test
    @DisplayName("참여자의 회차가 모임과 다르거나, 다른 매장 메뉴나 음수 단가가 담겨 있으면 500이고 저장하지 않는다")
    void stopsOnBrokenData() {
        Group two = group("bring-broken", 2);
        User host = two.get(0);
        long gathering = two.gathering();
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ? AND member_id = ?",
                gathering, two.get(1).id());
        assertError(bring(host, gathering, 2, 1), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("UPDATE participant SET active_slot_id = time_slot_id WHERE gathering_id = ?", gathering);

        rows.cart(gathering, rows.menu(slots.otherStore(), "다른 매장 메뉴", 5_000), 1, host.id());
        assertError(bring(host, gathering, 2, 1), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("DELETE FROM cart_item WHERE gathering_id = ?", gathering);
        // 합계가 양수여도 단가가 음수인 줄이 섞여 있으면 멈춘다
        rows.cart(gathering, meat(20_000), 1, host.id());
        rows.cart(gathering, meat(-1), 1, host.id());
        assertError(bring(host, gathering, 2, 1), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("DELETE FROM cart_item WHERE gathering_id = ?", gathering);

        assertThat(companions(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(2);
        assertThat(bring(host, gathering, 2, 1).status()).isEqualTo(200);
    }

    // 첫 번째가 예약자다. 나머지는 순서대로 초대 링크로 참여하고, 끝나면 버전은 사람 수와 같다
    private Group group(String prefix, int count) {
        List<User> users = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            users.add(user(prefix + "-" + i));
        }
        Invite invite = create(users.get(0), slot);
        for (User guest : users.subList(1, count)) {
            assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        }
        return new Group(users, invite.gatheringId());
    }

    private static boolean canJoin(User user, Invite invite) {
        Result preview = user.browser().get("/api/invites/" + invite.token());
        assertThat(preview.status()).isEqualTo(200);
        return preview.body().path("data").path("canJoin").asBoolean();
    }

    private static void assertSaved(Result result, int companionCount, int myShareUnits, int visitorCount,
                                    int draftRevision) {
        assertThat(result.status()).isEqualTo(200);
        JsonNode data = result.body().path("data");
        assertThat(data.path("companionCount").asInt()).isEqualTo(companionCount);
        assertThat(data.path("myShareUnits").asInt()).isEqualTo(myShareUnits);
        assertThat(data.path("visitorCount").asInt()).isEqualTo(visitorCount);
        assertThat(data.path("draftRevision").asInt()).isEqualTo(draftRevision);
    }

    private static void assertShown(JsonNode data, int visitorCount, long total, long myAmount, boolean confirmed) {
        assertThat(data.path("visitorCount").asInt()).isEqualTo(visitorCount);
        assertThat(data.path("totalAmount").asLong()).isEqualTo(total);
        assertThat(data.path("myAmount").asLong()).isEqualTo(myAmount);
        assertThat(data.path("confirmed").asBoolean()).isEqualTo(confirmed);
    }

    // excluded는 화면이 두 값으로 계산하는 0몫 동반인 수다
    private void assertMine(User me, long gatheringId, int companionCount, int myShareUnits, int excluded) {
        JsonNode data = finalCheckData(me, gatheringId);
        assertThat(data.has("myCompanionCount")).isTrue();
        int count = data.path("myCompanionCount").asInt();
        int units = data.path("myShareUnits").asInt();
        assertThat(count).isEqualTo(companionCount);
        assertThat(units).isEqualTo(myShareUnits);
        assertThat(count - (units - 1)).isEqualTo(excluded);
    }

    private static void assertInvalid(Result result, String field) {
        assertThat(result.status()).isEqualTo(400);
        assertThat(result.code()).isEqualTo("INVALID_INPUT");
        assertThat(result.body().path("errors").get(0).path("field").asString()).isEqualTo(field);
    }

    private static void assertSameNotFound(Result expected, Result actual) {
        assertError(actual, 404, "GATHERING_NOT_FOUND");
        assertThat(actual.body().path("message")).isEqualTo(expected.body().path("message"));
    }

    private record Group(List<User> users, long gathering) {

        User get(int index) {
            return users.get(index);
        }
    }
}

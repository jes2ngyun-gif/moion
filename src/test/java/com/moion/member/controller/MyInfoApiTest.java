package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.MyInfoFixture;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

// 실제 내장 서버의 가입·로그인·내 정보 API를 이용한다. 본인인증 조회에는 기존 대역을 쓴다.
class MyInfoApiTest extends SignupApiTestSupport {

    private static final String ME = "/api/members/me";
    private static final String EMAIL = email("my-info");
    private MyInfoFixture rows;

    @BeforeEach
    void prepareRows() {
        rows = new MyInfoFixture(jdbcTemplate);
    }

    @AfterEach
    void removeRows() {
        // 상위 클래스가 회원을 지우기 전에 외래 키로 연결된 행을 먼저 지운다.
        rows.cleanUp();
    }

    @Test
    @DisplayName("쿠키 없음·익명 CSRF 발급·가입 직후는 모두 401이다")
    void requiresLogin() {
        BrowserSession browser = new BrowserSession(port);
        assertRequired(browser.get(ME));
        browser.fetchCsrf();
        assertRequired(browser.get(ME));
        signup(browser, EMAIL, "본인");
        assertRequired(browser.get(ME));
    }

    @Test
    @DisplayName("로그인 직후 별도 CSRF 헤더 없이 본인 6필드와 빈 배열을 받고 캐시하지 않는다")
    void returnsOnlyMyFields() {
        BrowserSession browser = newSession();
        long me = login(browser);
        String before = browser.sessionId();

        Result result = browser.get(ME);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().propertyNames()).containsExactlyInAnyOrder("success", "code", "message", "data");
        assertThat(result.body().path("success").asBoolean()).isTrue();
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("message").asString()).isEqualTo("내 정보를 조회했습니다.");
        JsonNode data = result.body().path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder(
                "memberId", "email", "name", "identityVerified", "activeGatherings", "staffStores");
        assertNumber(data, "memberId", me);
        assertThat(data.path("email").asString()).isEqualTo(EMAIL);
        assertThat(data.path("name").asString()).isEqualTo("본인");
        assertThat(data.path("identityVerified").isBoolean()).isTrue();
        assertThat(data.path("identityVerified").asBoolean()).isTrue();
        assertThat(data.path("activeGatherings").isArray()).isTrue();
        assertThat(data.path("activeGatherings").size()).isZero();
        assertThat(data.path("staffStores").isArray()).isTrue();
        assertThat(data.path("staffStores").size()).isZero();
        assertThat(before != null && before.equals(browser.sessionId())).isTrue();
    }

    @Test
    @DisplayName("다른 회원의 번호를 쿼리에 넣어도 두 브라우저는 각자 정보와 소속만 받는다")
    void ignoresRequestedMemberId() {
        BrowserSession a = newSession();
        long me = login(a);
        BrowserSession b = newSession();
        long other = signup(b, email("other"), "다른회원");
        assertThat(b.login(email("other"), PASSWORD).status()).isEqualTo(200);
        long store = rows.store();
        long slot = rows.slot(store);
        long group = rows.gathering(other, slot, "EDITING");
        rows.grant(other, store, rows.operator());

        Result result = a.get(ME + "?memberId=" + other + "&storeId=" + store);
        assertThat(result.status()).isEqualTo(200);
        JsonNode mine = result.body().path("data");
        assertNumber(mine, "memberId", me);
        assertThat(mine.path("email").asString()).isEqualTo(EMAIL);
        assertThat(mine.path("activeGatherings").size()).isZero();
        assertThat(mine.path("staffStores").size()).isZero();

        JsonNode theirs = data(b);
        assertNumber(theirs, "memberId", other);
        assertGroup(theirs.path("activeGatherings").get(0), group, slot);
        assertStore(theirs.path("staffStores").get(0), store);
    }

    @Test
    @DisplayName("예약자와 참여자 모임, 편집과 편집 잠금, 두 매장이 각각 두 건씩 정렬된다")
    void returnsIndependentSortedLists() {
        BrowserSession browser = newSession();
        long me = login(browser);
        long other = signup(newSession(), email("host"), "다른회원");
        long firstStore = rows.store();
        long secondStore = rows.store();
        long firstSlot = rows.slot(firstStore);
        long secondSlot = rows.slot(secondStore);
        // 모임 ID와 회차 ID가 서로 반대 순서가 되도록 만든다.
        long firstGroup = rows.gathering(other, secondSlot, "EDIT_LOCKED");
        long secondGroup = rows.gathering(me, firstSlot, "EDITING");
        rows.join(firstGroup, me, secondSlot);
        long operator = rows.operator();
        rows.grant(me, secondStore, operator);
        rows.grant(me, firstStore, operator);

        JsonNode result = data(browser);
        JsonNode groups = result.path("activeGatherings");
        JsonNode stores = result.path("staffStores");
        assertThat(groups.size()).isEqualTo(2);
        assertGroup(groups.get(0), firstGroup, secondSlot);
        assertGroup(groups.get(1), secondGroup, firstSlot);
        assertThat(stores.size()).isEqualTo(2);
        assertStore(stores.get(0), firstStore);
        assertStore(stores.get(1), secondStore);
    }

    @Test
    @DisplayName("나감·내보내기·종료된 모임은 이력이 남아도 나오지 않는다")
    void excludesFormerParticipation() {
        BrowserSession browser = newSession();
        long me = login(browser);
        long other = signup(newSession(), email("host"), "예약자");
        long store = rows.store();
        for (String status : List.of("LEFT", "KICKED")) {
            long slot = rows.slot(store);
            long group = rows.gathering(other, slot, "EDITING");
            rows.join(group, me, slot);
            jdbcTemplate.update("""
                    UPDATE participant SET status = ?, left_at = NOW(6), active_slot_id = NULL
                    WHERE member_id = ? AND gathering_id = ?
                    """, status, me, group);
        }
        long closed = rows.gathering(me, rows.slot(store), "CLOSED");
        jdbcTemplate.update("UPDATE gathering SET closed_at = NOW(6) WHERE id = ?", closed);
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ?", closed);

        assertThat(data(browser).path("activeGatherings").size()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM participant WHERE member_id = ?",
                Integer.class, me)).isEqualTo(3);
    }

    @Test
    @DisplayName("참여 회차가 없거나 모임 회차와 다르면 제외하고 일치하면 새 회차를 반환한다")
    void followsCurrentSlot() {
        BrowserSession browser = newSession();
        long me = login(browser);
        long store = rows.store();
        long oldSlot = rows.slot(store);
        long newSlot = rows.slot(store);
        long group = rows.gathering(me, oldSlot, "EDITING");

        // 정상 전이는 한 트랜잭션이다. 여기서는 방어 조건 검사용 불일치 행도 따로 만든다.
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ?", group);
        assertThat(data(browser).path("activeGatherings").size()).isZero();
        jdbcTemplate.update("UPDATE participant SET active_slot_id = ? WHERE gathering_id = ?", newSlot, group);
        assertThat(data(browser).path("activeGatherings").size()).isZero();
        jdbcTemplate.update("UPDATE gathering SET time_slot_id = ? WHERE id = ?", newSlot, group);
        assertThat(data(browser).path("activeGatherings").size()).isZero();
        jdbcTemplate.update("UPDATE participant SET time_slot_id = ? WHERE gathering_id = ?", newSlot, group);
        assertGroup(data(browser).path("activeGatherings").get(0), group, newSlot);
    }

    @Test
    @DisplayName("매장 거절 등으로 편집에 복귀하면 유지하고 모임 자체가 닫히면 제외한다")
    void distinguishesEditingFromClosed() {
        BrowserSession browser = newSession();
        long me = login(browser);
        long slot = rows.slot(rows.store());
        long group = rows.gathering(me, slot, "EDIT_LOCKED");
        jdbcTemplate.update("UPDATE gathering SET status = 'EDITING' WHERE id = ?", group);
        assertGroup(data(browser).path("activeGatherings").get(0), group, slot);

        // 이전 참여 행이 남아 있어도 모임의 종료 상태를 우선한다.
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED' WHERE id = ?", group);
        assertThat(data(browser).path("activeGatherings").size()).isZero();
    }

    @Test
    @DisplayName("같은 세션에서 권한 회수 직후 사라지고 재부여하면 새 이력 한 건만 보인다")
    void refreshesStaffWithoutRelogin() {
        BrowserSession browser = newSession();
        long me = login(browser);
        long store = rows.store();
        long admin = rows.operator();
        long grant = rows.grant(me, store, admin);
        assertStore(data(browser).path("staffStores").get(0), store);

        rows.revoke(grant, admin);
        assertThat(data(browser).path("staffStores").size()).isZero();

        long newGrant = rows.grant(me, store, admin);
        assertThat(newGrant).isNotEqualTo(grant);
        JsonNode stores = data(browser).path("staffStores");
        assertThat(stores.size()).isEqualTo(1);
        assertStore(stores.get(0), store);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM store_staff WHERE member_id = ? AND store_id = ?",
                Integer.class, me, store)).isEqualTo(2);
    }

    @Test
    @DisplayName("운영자 자격은 직원 소속을 만들지 않으며 회수 흔적이 있는 행도 제외한다")
    void requiresValidStaffGrant() {
        BrowserSession browser = newSession();
        long me = login(browser);
        jdbcTemplate.update("UPDATE member SET is_operator = TRUE WHERE id = ?", me);
        assertThat(data(browser).path("staffStores").size()).isZero();
        long grant = rows.grant(me, rows.store(), rows.operator());
        jdbcTemplate.update("UPDATE store_staff SET revoked_at = NOW(6) WHERE id = ?", grant);
        assertThat(data(browser).path("staffStores").size()).isZero();
    }

    @Test
    @DisplayName("로그아웃한 쿠키로는 401이고 다시 로그인하면 같은 모임과 매장 번호를 찾는다")
    void restoresIdsAfterRelogin() {
        BrowserSession browser = newSession();
        String anonymous = browser.sessionId();
        long me = login(browser);
        long store = rows.store();
        long slot = rows.slot(store);
        long group = rows.gathering(me, slot, "EDITING");
        rows.grant(me, store, rows.operator());
        JsonNode before = data(browser);
        assertRequired(browser.replay(ME, anonymous));
        String old = browser.sessionId();

        browser.fetchCsrf();
        assertThat(browser.postWithToken("/api/auth/logout", null, browser.csrfToken()).status()).isEqualTo(200);
        assertRequired(browser.replay(ME, old));
        assertRequired(browser.get(ME));
        browser.fetchCsrf();
        assertThat(browser.login(EMAIL, PASSWORD).status()).isEqualTo(200);
        JsonNode after = data(browser);
        assertThat(after).isEqualTo(before);
        assertGroup(after.path("activeGatherings").get(0), group, slot);
        assertStore(after.path("staffStores").get(0), store);
    }

    @Test
    @DisplayName("로그인 후 비활성으로 바뀐 회원에게는 이전 개인 정보를 돌려주지 않는다")
    void rejectsWithdrawnMember() {
        BrowserSession browser = newSession();
        long me = login(browser);
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", me);
        assertRequired(browser.get(ME));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM member WHERE id = ?",
                String.class, me)).isEqualTo("WITHDRAWN");
    }

    @Test
    @DisplayName("반복 조회해도 회원·참여·직원 상태와 기존 CSRF는 유지된다")
    void doesNotChangeState() {
        BrowserSession browser = newSession();
        long me = login(browser);
        long store = rows.store();
        rows.gathering(me, rows.slot(store), "EDITING");
        rows.grant(me, store, rows.operator());
        browser.fetchCsrf();
        var before = snapshot(me);
        assertThat(before).hasSize(1);

        JsonNode first = data(browser);
        assertThat(data(browser)).isEqualTo(first);
        assertThat(snapshot(me)).isEqualTo(before);
        assertThat(browser.postWithToken("/api/auth/logout", null, browser.csrfToken()).status()).isEqualTo(200);
    }

    private long signup(BrowserSession browser, String address, String name) {
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, name));
        Result result = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(result.status()).isEqualTo(201);
        return result.body().path("data").path("memberId").asLong();
    }

    private long login(BrowserSession browser) {
        long id = signup(browser, EMAIL, "본인");
        assertThat(browser.login(EMAIL, PASSWORD).status()).isEqualTo(200);
        return id;
    }

    private JsonNode data(BrowserSession browser) {
        Result response = browser.get(ME);
        assertThat(response.status()).isEqualTo(200);
        return response.body().path("data");
    }

    private void assertRequired(Result result) {
        assertThat(result.status()).isEqualTo(401);
        assertThat(result.code()).isEqualTo("AUTH_REQUIRED");
        assertThat(result.body().path("success").asBoolean()).isFalse();
        assertThat(result.body().has("data")).isFalse();
        assertThat(result.body().path("errors").isArray()).isTrue();
        assertThat(result.body().path("errors").size()).isZero();
        assertThat(result.body().path("timestamp").asString()).isNotBlank();
    }

    private void assertNumber(JsonNode node, String key, long expected) {
        assertThat(node.path(key).isIntegralNumber()).isTrue();
        assertThat(node.path(key).asLong()).isEqualTo(expected);
    }

    private void assertGroup(JsonNode group, long id, long slotId) {
        assertThat(group.propertyNames()).containsExactlyInAnyOrder("gatheringId", "timeSlotId");
        assertNumber(group, "gatheringId", id);
        assertNumber(group, "timeSlotId", slotId);
    }

    private void assertStore(JsonNode store, long id) {
        assertThat(store.propertyNames()).containsExactly("storeId");
        assertNumber(store, "storeId", id);
    }

    private List<java.util.Map<String, Object>> snapshot(long memberId) {
        return jdbcTemplate.queryForList("""
                SELECT m.status AS member_status, m.is_operator, p.status AS participant_status,
                       p.active_slot_id, g.status AS gathering_status, g.draft_revision,
                       s.status AS staff_status, s.granted_at, s.revoked_at
                FROM member m
                JOIN participant p ON p.member_id = m.id
                JOIN gathering g ON g.id = p.gathering_id
                JOIN store_staff s ON s.member_id = m.id
                WHERE m.id = ?
                """, memberId);
    }
}

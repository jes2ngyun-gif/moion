package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.GatheringDetailFixture;
import com.moion.gathering.support.GatheringFixture;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.MyInfoFixture;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.JsonNode;

// 가입·로그인·모임 생성·상세 조회는 실제 API를 쓴다. 아직 API가 없는 상태(참여, 차단, 확정 등)는 SQL로 준비한다
class GatheringDetailApiTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/gatherings";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final LocalDateTime JOINED = DAY.atTime(12, 0).plusNanos(1_000);
    // 모든 참여자가 받는 14개 필드. 편집 중인 예약자만 blockedMembers를 더 받는다
    private static final String[] BASE_FIELDS = {"gatheringId", "gatheringStatus", "draftRevision", "timeSlotId",
            "visitorCount", "payerCount", "menus", "cartItems", "orderSheet", "inviteLink", "storeRequestId",
            "reservationId", "lastInviteVersion", "myJoinedAt"};

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture slots;
    private GatheringFixture gatherings;
    private GatheringDetailFixture rows;
    private MyInfoFixture staff;
    private long store;
    private long slot;

    @BeforeEach
    void prepareRows() {
        slots = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        gatherings = new GatheringFixture(jdbcTemplate);
        rows = new GatheringDetailFixture(jdbcTemplate);
        staff = new MyInfoFixture(jdbcTemplate);
        store = slots.targetStore();
        slot = slots.slot(store, DAY.atTime(19, 0), 20, 14);
    }

    // 주문서·장바구니·메뉴 -> 모임 -> 직원 -> 회차·매장 순서로 지운다. 회원은 상위 클래스가 마지막에 지운다
    @AfterEach
    void removeRows() {
        rows.cleanUp();
        gatherings.cleanUp();
        staff.cleanUp();
        slots.cleanUp();
    }

    @Test
    @DisplayName("로그인하지 않았거나 탈퇴한 회원은 401, 1 이상의 정수가 아닌 모임 번호는 400이다")
    void checksLoginAndPath() {
        BrowserSession host = newSession();
        long me = login(host, "detail-auth");
        long gathering = create(host);

        assertError(newSession().get(PATH + "/" + gathering), 401, "AUTH_REQUIRED");
        assertError(newSession().get(PATH + "/abc"), 401, "AUTH_REQUIRED");
        for (String invalid : new String[] {"0", "-1", "+1", "01", "1.0", "abc", "%201", "9223372036854775808"}) {
            Result result = host.get(PATH + "/" + invalid);
            assertThat(result.status()).as(invalid).isEqualTo(400);
            assertThat(result.code()).isEqualTo("INVALID_INPUT");
            assertThat(result.body().path("errors").size()).isEqualTo(1);
            assertThat(result.body().path("errors").get(0).path("field").asString()).isEqualTo("gatheringId");
            assertThat(result.body().path("errors").get(0).path("reason").asString())
                    .isEqualTo("올바른 모임 번호를 입력해 주세요.");
        }

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", me);
        assertError(host.get(PATH + "/" + gathering), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("없는 모임, 무관한 회원, 나간 사람, 내보낸 사람, 직원 자격만 있는 사람, 종료된 모임은 모두 같은 404다")
    void hidesGatheringFromOutsiders() {
        BrowserSession host = newSession();
        long hostId = login(host, "detail-owner");
        BrowserSession other = newSession();
        long otherId = login(other, "detail-other");
        long gathering = create(host);

        Result missing = host.get(PATH + "/" + (gathering + 100_000));
        assertError(missing, 404, "GATHERING_NOT_FOUND");
        assertThat(missing.body().path("message").asString()).isEqualTo("모임을 찾을 수 없습니다.");
        assertSame404(other.get(PATH + "/" + gathering), missing);

        // 그 매장의 직원이어도 참여자가 아니면 모임 상세는 볼 수 없다
        staff.grant(otherId, store, hostId);
        assertSame404(other.get(PATH + "/" + gathering), missing);

        rows.join(gathering, otherId, slot, JOINED);
        assertThat(other.get(PATH + "/" + gathering).status()).isEqualTo(200);
        rows.leave(gathering, otherId, "LEFT");
        assertSame404(other.get(PATH + "/" + gathering), missing);
        rows.leave(gathering, otherId, "KICKED");
        assertSame404(other.get(PATH + "/" + gathering), missing);

        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertSame404(host.get(PATH + "/" + gathering), missing);
    }

    @Test
    @DisplayName("생성 응답을 놓친 예약자는 내 정보의 모임 번호로 같은 초대 링크를 찾고, 여러 번 조회해도 아무것도 바뀌지 않는다")
    void recoversLinkWithoutIssuing() {
        BrowserSession host = newSession();
        long me = login(host, "detail-recover");
        clock.set(JOINED.atZone(SEOUL).toInstant());
        Result created = host.postWithToken(PATH, "{\"timeSlotId\":" + slot + "}", host.csrfToken());
        String issuedUrl = created.body().path("data").path("inviteLink").path("url").asString();

        long found = host.get("/api/members/me").body().path("data").path("activeGatherings").get(0)
                .path("gatheringId").asLong();
        rows.track(found);
        String before = state(found);
        Result result = host.get(PATH + "/" + found);
        host.get(PATH + "/" + found);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("message").asString()).isEqualTo("모임을 조회했습니다.");
        JsonNode data = result.body().path("data");
        assertThat(data.propertyNames()).contains(BASE_FIELDS).contains("blockedMembers").hasSize(15);
        assertThat(data.path("gatheringStatus").asString()).isEqualTo("EDITING");
        assertThat(data.path("draftRevision").asInt()).isEqualTo(1);
        assertThat(data.path("timeSlotId").asLong()).isEqualTo(slot);
        assertThat(data.path("inviteLink").propertyNames()).containsExactlyInAnyOrder("version", "url");
        assertThat(data.path("inviteLink").path("url").asString()).isNotEmpty().isEqualTo(issuedUrl);
        assertThat(data.path("lastInviteVersion").asInt()).isEqualTo(1);
        assertThat(data.path("myJoinedAt").asString()).isEqualTo("2026-12-20T12:00:00.000001+09:00");
        // 값이 없는 필드도 키는 남고 null이다. 차단이 없으면 빈 배열이다
        assertThat(data.path("orderSheet").isNull()).isTrue();
        assertThat(data.path("storeRequestId").isNull()).isTrue();
        assertThat(data.path("reservationId").isNull()).isTrue();
        assertThat(data.path("blockedMembers").isArray()).isTrue();
        assertThat(data.path("blockedMembers").isEmpty()).isTrue();

        assertThat(gatherings.linkCount(me)).isEqualTo(1);
        assertThat(state(found)).isEqualTo(before);
        assertThat(slots.securedCount(slot)).isEqualTo(14);
    }

    @Test
    @DisplayName("방문 인원은 0몫 동반인까지 세고, 메뉴와 장바구니가 여러 줄이어도 인원이 늘지 않는다")
    void countsVisitorsOnce() {
        BrowserSession host = newSession();
        long hostId = login(host, "detail-count-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "detail-count-guest");
        long goneId = login(newSession(), "detail-count-gone");
        long gathering = create(host);
        long guestRow = rows.join(gathering, guestId, slot, JOINED);
        rows.companion(guestRow, 0);
        rows.companion(guestRow, 1);
        // 나간 사람과 그 동반인은 세지 않는다
        rows.companion(rows.join(gathering, goneId, slot, JOINED), 1);
        rows.leave(gathering, goneId, "LEFT");
        for (int i = 1; i <= 3; i++) {
            rows.cart(gathering, rows.menu(store, "메뉴 " + i, 1_000L * i), i, hostId);
        }

        JsonNode data = detail(guest, gathering);

        // 예약자 1 + 참여자 1 + 동반인 2
        assertThat(data.path("visitorCount").asInt()).isEqualTo(4);
        assertThat(data.path("payerCount").asInt()).isEqualTo(2);
        assertThat(data.path("menus").size()).isEqualTo(3);
        assertThat(data.path("cartItems").size()).isEqualTo(3);
    }

    @Test
    @DisplayName("편집 중에는 판매 중인 선주문 가능 메뉴만 현재 가격으로 보이고, 판매 중지된 메뉴도 담아 둔 수량은 남는다")
    void showsOrderableMenusAndCart() {
        BrowserSession host = newSession();
        long hostId = login(host, "detail-menu");
        long gathering = create(host);
        long meat = rows.menu(store, "고기 1인분", 20_000);
        long stopped = rows.menu(store, "판매 중지 메뉴", 9_000, true, false, "SOLD_OUT");
        rows.menu(store, "현장 주문 전용", 5_000, false, false, "ON_SALE");
        rows.menu(store, "소주", 5_000, false, true, "ON_SALE");
        rows.menu(slots.otherStore(), "다른 매장 메뉴", 7_000);
        rows.cart(gathering, stopped, 2, hostId);
        rows.cart(gathering, meat, 6, hostId);

        JsonNode data = detail(host, gathering);
        assertThat(data.path("menus").toString())
                .isEqualTo("[{\"menuId\":" + meat + ",\"name\":\"고기 1인분\",\"unitPrice\":20000}]");
        assertThat(data.path("cartItems").toString()).isEqualTo("[{\"menuId\":" + meat + ",\"quantity\":6},"
                + "{\"menuId\":" + stopped + ",\"quantity\":2}]");

        jdbcTemplate.update("UPDATE menu SET price = 22000 WHERE id = ?", meat);
        assertThat(detail(host, gathering).path("menus").get(0).path("unitPrice").asLong()).isEqualTo(22_000);
    }

    @Test
    @DisplayName("확정 뒤 단가가 20,000원에서 22,000원으로 올라도 주문서는 120,000원이고 현재 시도의 요청·예약만 보인다")
    void showsConfirmedOrderSheet() {
        BrowserSession host = newSession();
        long hostId = login(host, "detail-locked-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "detail-locked-guest");
        long gathering = create(host);
        rows.join(gathering, guestId, slot, JOINED);
        long meat = rows.menu(store, "고기 1인분", 20_000);
        rows.cart(gathering, meat, 6, hostId);
        // 첫 시도는 예약까지 갔다가 무효가 됐다. 두 번째 시도에 섞이면 안 된다
        long oldSheet = rows.orderSheet(gathering, 1, slot, 2, 40_000);
        rows.reservation(rows.storeRequest(oldSheet, "ACCEPTED"), oldSheet, 2);
        rows.reopen(gathering);
        long sheet = rows.orderSheet(gathering, 2, slot, 6, 120_000);
        rows.orderItem(sheet, meat, "고기 1인분", 20_000, 6);
        rows.payer(gathering, sheet, slot, hostId, 4, 80_000);
        rows.payer(gathering, sheet, slot, guestId, 2, 40_000);
        long request = rows.storeRequest(sheet, "PENDING");
        rows.lock(gathering);
        jdbcTemplate.update("UPDATE menu SET price = 22000, name = '고기 1인분(인상)' WHERE id = ?", meat);

        for (BrowserSession viewer : new BrowserSession[] {host, guest}) {
            JsonNode data = detail(viewer, gathering);
            // 확정 뒤에는 예약자에게도 차단 목록 키가 없다
            assertThat(data.propertyNames()).containsExactlyInAnyOrder(BASE_FIELDS);
            assertThat(data.path("gatheringStatus").asString()).isEqualTo("EDIT_LOCKED");
            assertThat(data.path("menus").isEmpty()).isTrue();
            assertThat(data.path("cartItems").isEmpty()).isTrue();
            // 분담 몫(6)이 아니라 결제하는 계정 수(2)다
            assertThat(data.path("visitorCount").asInt()).isEqualTo(6);
            assertThat(data.path("payerCount").asInt()).isEqualTo(2);
            assertThat(data.path("orderSheet").toString()).isEqualTo("{\"orderSheetId\":" + sheet
                    + ",\"version\":2,\"items\":[{\"menuId\":" + meat
                    + ",\"name\":\"고기 1인분\",\"unitPrice\":20000,\"quantity\":6,\"lineAmount\":120000}]"
                    + ",\"totalAmount\":120000}");
            assertThat(data.path("inviteLink").isNull()).isTrue();
            assertThat(data.path("lastInviteVersion").asInt()).isEqualTo(1);
            assertThat(data.path("storeRequestId").asLong()).isEqualTo(request);
            assertThat(data.path("reservationId").isNull()).isTrue();
        }

        long reservation = rows.reservation(request, sheet, 6);
        assertThat(detail(host, gathering).path("reservationId").asLong()).isEqualTo(reservation);
    }

    @Test
    @DisplayName("확정으로 닫힌 링크는 편집으로 돌아와도 되살아나지 않고, 새로 발급하면 새 링크만 보인다")
    void keepsClosedLinkClosed() {
        BrowserSession host = newSession();
        login(host, "detail-link");
        long gathering = create(host);
        long sheet = rows.orderSheet(gathering, 1, slot, 1, 20_000);
        rows.storeRequest(sheet, "REJECTED");
        rows.lock(gathering);
        rows.reopen(gathering);

        JsonNode reopened = detail(host, gathering);
        assertThat(reopened.path("gatheringStatus").asString()).isEqualTo("EDITING");
        assertThat(reopened.path("inviteLink").isNull()).isTrue();
        assertThat(reopened.path("lastInviteVersion").asInt()).isEqualTo(1);
        // 거절된 이전 주문서와 요청도 편집 화면에 나오지 않는다
        assertThat(reopened.path("orderSheet").isNull()).isTrue();
        assertThat(reopened.path("storeRequestId").isNull()).isTrue();

        rows.link(gathering, 2, "detail-second-token");
        JsonNode reissued = detail(host, gathering);
        assertThat(reissued.path("inviteLink").path("version").asInt()).isEqualTo(2);
        assertThat(reissued.path("inviteLink").path("url").asString()).endsWith("/i/detail-second-token");

        // 19시 회차의 참여 마감은 17:00 정각이다
        at(DAY.atTime(17, 0));
        assertThat(detail(host, gathering).path("inviteLink").isNull()).isFalse();
        clock.set(DAY.atTime(17, 0).plusNanos(1_000).atZone(SEOUL).toInstant());
        assertThat(detail(host, gathering).path("inviteLink").isNull()).isTrue();

        at(DAY.atTime(16, 0));
        rows.closeLink(gathering, "REVOKED");
        JsonNode revoked = detail(host, gathering);
        assertThat(revoked.path("inviteLink").isNull()).isTrue();
        assertThat(revoked.path("lastInviteVersion").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("차단 목록은 편집 중인 예약자에게만 보이고, 해제한 차단은 빠지며, 다른 참여자에게는 키 자체가 없다")
    void showsBlockedMembersOnlyToHost() {
        BrowserSession host = newSession();
        long hostId = login(host, "detail-block-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "detail-block-guest");
        long blockedId = login(newSession(), "detail-blocked");
        long releasedId = login(newSession(), "detail-released");
        long gathering = create(host);
        rows.join(gathering, guestId, slot, JOINED);
        rows.unblock(rows.block(gathering, releasedId, hostId));
        long block = rows.block(gathering, blockedId, hostId);

        assertThat(detail(host, gathering).path("blockedMembers").toString())
                .isEqualTo("[{\"memberId\":" + blockedId + ",\"blockId\":" + block + ",\"displayName\":\"회원\"}]");
        assertThat(detail(guest, gathering).propertyNames()).containsExactlyInAnyOrder(BASE_FIELDS);
    }

    @Test
    @DisplayName("참여 시각은 본인의 현재 참여 기준이다. 나갔다가 다시 들어오면 새 시각으로 바뀐다")
    void showsMyCurrentJoinTime() {
        BrowserSession host = newSession();
        login(host, "detail-join-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "detail-join-guest");
        long gathering = create(host);
        rows.join(gathering, guestId, slot, JOINED);
        assertThat(detail(guest, gathering).path("myJoinedAt").asString())
                .isEqualTo("2026-12-20T12:00:00.000001+09:00");

        rows.leave(gathering, guestId, "LEFT");
        rows.rejoin(gathering, guestId, DAY.atTime(13, 30, 0).plusNanos(123_456_000));

        assertThat(detail(guest, gathering).path("myJoinedAt").asString())
                .isEqualTo("2026-12-20T13:30:00.123456+09:00");
    }

    @Test
    @DisplayName("다른 매장 메뉴가 섞였거나 확정 상태에 주문서가 없으면 일부만 보여 주지 않고 500이다")
    void stopsOnBrokenData() {
        BrowserSession host = newSession();
        long hostId = login(host, "detail-broken");
        long gathering = create(host);
        long foreign = rows.menu(slots.otherStore(), "다른 매장 메뉴", 7_000);
        rows.cart(gathering, foreign, 1, hostId);
        assertError(host.get(PATH + "/" + gathering), 500, "INTERNAL_ERROR");

        rows.lock(gathering);
        assertError(host.get(PATH + "/" + gathering), 500, "INTERNAL_ERROR");
        long sheet = rows.orderSheet(gathering, 1, slot, 1, 7_000);
        assertThat(host.get(PATH + "/" + gathering).status()).isEqualTo(200);
        rows.orderItem(sheet, foreign, "다른 매장 메뉴", 7_000, 1);
        assertError(host.get(PATH + "/" + gathering), 500, "INTERNAL_ERROR");
    }

    // 가입 인증과 로그인은 기본 시각(START)에서 끝낸다
    private long login(BrowserSession browser, String localPart) {
        String address = email(localPart);
        clock.set(START);
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result signup = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(signup.status()).isEqualTo(201);
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
        return signup.body().path("data").path("memberId").asLong();
    }

    // 회차 당일 16:00에 실제 API로 모임을 만든다
    private long create(BrowserSession host) {
        at(DAY.atTime(16, 0));
        Result result = host.postWithToken(PATH, "{\"timeSlotId\":" + slot + "}", host.csrfToken());
        assertThat(result.status()).isEqualTo(201);
        return rows.track(result.body().path("data").path("gatheringId").asLong());
    }

    private JsonNode detail(BrowserSession browser, long gatheringId) {
        Result result = browser.get(PATH + "/" + gatheringId);
        assertThat(result.status()).isEqualTo(200);
        return result.body().path("data");
    }

    private void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }

    // 조회 전후가 같아야 하는 값: 모임·참여·링크 행과 확인 기록 수, 좌석·주문서·알림 등
    private String state(long gatheringId) {
        return gatherings.gathering(gatheringId) + "|" + gatherings.participant(gatheringId) + "|"
                + gatherings.link(gatheringId) + "|" + gatherings.untouchedCounts() + "|"
                + jdbcTemplate.queryForObject("SELECT COUNT(*) FROM amount_confirmation", Integer.class);
    }

    private void assertError(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.code()).isEqualTo(code);
        assertThat(result.body().path("errors").isEmpty()).isTrue();
        assertThat(result.body().has("data")).isFalse();
    }

    // 시각을 뺀 나머지가 없는 모임의 응답과 같아야 모임이 있다는 사실이 드러나지 않는다
    private void assertSame404(Result result, Result missing) {
        assertError(result, 404, "GATHERING_NOT_FOUND");
        assertThat(result.body().propertyNames()).isEqualTo(missing.body().propertyNames());
        assertThat(result.body().path("message")).isEqualTo(missing.body().path("message"));
    }
}

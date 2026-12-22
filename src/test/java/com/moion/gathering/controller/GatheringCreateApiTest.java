package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.GatheringFixture;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.JsonNode;

// 실제 내장 서버의 가입·로그인과 모임 생성 API를 쓴다. 매장과 회차는 SQL로 준비한다
class GatheringCreateApiTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/gatherings";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final String REQUIRED = "회차를 선택해 주세요.";
    private static final String INVALID = "올바른 회차 번호를 입력해 주세요.";
    private static final String SLOT_ONLY = "회차 번호 외의 값은 보낼 수 없습니다.";

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture rows;
    private GatheringFixture gatherings;

    @BeforeEach
    void prepareRows() {
        rows = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        gatherings = new GatheringFixture(jdbcTemplate);
    }

    // 모임 -> 회차·매장 순서로 지운다. 회원은 상위 클래스가 마지막에 지운다
    @AfterEach
    void removeRows() {
        gatherings.cleanUp();
        rows.cleanUp();
    }

    @Test
    @DisplayName("CSRF 토큰이 없거나 틀리면 403, 올바른 토큰의 익명 세션과 탈퇴 회원의 세션은 401이고 아무것도 생기지 않는다")
    void checksCsrfBeforeLogin() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        long me = login(browser, email("csrf"));
        at(DAY.atTime(16, 0));

        assertError(browser.postWithToken(PATH, body(slot), null), 403, "CSRF_INVALID");
        assertError(browser.postWithToken(PATH, body(slot), "wrong-token"), 403, "CSRF_INVALID");

        BrowserSession anonymous = newSession();
        assertError(anonymous.postWithToken(PATH, body(slot), anonymous.csrfToken()), 401, "AUTH_REQUIRED");

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", me);
        assertError(create(browser, body(slot)), 401, "AUTH_REQUIRED");
        assertThat(gatherings.gatheringCount(me)).isZero();
    }

    @Test
    @DisplayName("timeSlotId 누락·null·문자열·실수·boolean·0 이하·Long 초과와 추가 필드는 400이고 필드와 사유 1건을 담는다")
    void rejectsInvalidBody() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        long me = login(browser, email("body"));
        at(DAY.atTime(16, 0));

        assertInvalid(create(browser, "{}"), "timeSlotId", REQUIRED);
        assertInvalid(create(browser, "{\"timeSlotId\":null}"), "timeSlotId", REQUIRED);
        assertInvalid(create(browser, "{\"timeSlotId\":\"" + slot + "\"}"), "timeSlotId", INVALID);
        assertInvalid(create(browser, "{\"timeSlotId\":" + slot + ".0}"), "timeSlotId", INVALID);
        assertInvalid(create(browser, "{\"timeSlotId\":1.5}"), "timeSlotId", INVALID);
        assertInvalid(create(browser, "{\"timeSlotId\":true}"), "timeSlotId", INVALID);
        assertInvalid(create(browser, "{\"timeSlotId\":0}"), "timeSlotId", INVALID);
        assertInvalid(create(browser, "{\"timeSlotId\":-1}"), "timeSlotId", INVALID);
        assertInvalid(create(browser, "{\"timeSlotId\":9223372036854775808}"), "timeSlotId", INVALID);
        // 회원 번호를 본문으로 지정하려는 요청은 추가 필드로 거부한다
        assertInvalid(create(browser, "{\"timeSlotId\":" + slot + ",\"hostMemberId\":1}"), "hostMemberId", SLOT_ONLY);
        assertInvalid(create(browser, "{\"memberId\":1}"), "memberId", SLOT_ONLY);
        assertInvalid(create(browser, "[" + slot + "]"), "timeSlotId", SLOT_ONLY);
        assertInvalid(create(browser, String.valueOf(slot)), "timeSlotId", SLOT_ONLY);

        // 손상된 JSON은 기존 공통 처리 그대로다. 상태와 코드만 확인한다
        assertError(create(browser, "{\"timeSlotId\":"), 400, "INVALID_INPUT");
        assertThat(gatherings.gatheringCount(me)).isZero();
    }

    @Test
    @DisplayName("없는 회차와 다른 매장의 회차는 같은 404이고 errors는 빈 배열이다")
    void hidesOtherStoreSlot() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);
        long otherStoreSlot = rows.slot(rows.otherStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        long me = login(browser, email("not-found"));
        at(DAY.atTime(16, 0));

        Result missing = create(browser, body(slot + 100_000));
        Result other = create(browser, body(otherStoreSlot));

        assertError(missing, 404, "TIME_SLOT_NOT_FOUND");
        assertError(other, 404, "TIME_SLOT_NOT_FOUND");
        assertThat(other.body().path("message").asString())
                .isEqualTo(missing.body().path("message").asString())
                .isEqualTo("선택한 회차를 찾을 수 없습니다.");
        assertThat(gatherings.gatheringCount(me)).isZero();
    }

    @Test
    @DisplayName("설정 매장이 없으면 404가 아니라 500이고 내부 사유를 응답에 싣지 않는다")
    void failsWhenStoreIsMissing() {
        BrowserSession browser = newSession();
        login(browser, email("no-store"));
        at(DAY.atTime(16, 0));

        Result result = create(browser, body(1));

        assertError(result, 500, "INTERNAL_ERROR");
        assertThat(result.body().toString()).doesNotContain("storeId").doesNotContain("900001");
    }

    @Test
    @DisplayName("성공하면 201과 6개 필드를 주고 모임·예약자 참여·버전 1 링크가 같은 시각으로 연결된다")
    void createsGatheringWithHostAndFirstLink() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 14);
        BrowserSession browser = newSession();
        long me = login(browser, email("host"));
        // 나노초까지 있는 시각. 저장값은 마이크로초로 잘린다
        clock.set(DAY.atTime(16, 0, 0).plusNanos(123_456_789).atZone(SEOUL).toInstant());
        LocalDateTime saved = DAY.atTime(16, 0, 0).plusNanos(123_456_000);
        String before = gatherings.untouchedCounts();

        Result result = create(browser, body(slot));

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().propertyNames()).containsExactlyInAnyOrder("success", "code", "message", "data");
        assertThat(result.body().path("success").asBoolean()).isTrue();
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("message").asString()).isEqualTo("모임을 만들었습니다.");
        JsonNode data = result.body().path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("gatheringId", "hostMemberId", "timeSlotId",
                "gatheringStatus", "draftRevision", "inviteLink");
        long gatheringId = data.path("gatheringId").asLong();
        assertThat(gatheringId).isPositive();
        assertThat(data.path("hostMemberId").asLong()).isEqualTo(me);
        assertThat(data.path("timeSlotId").asLong()).isEqualTo(slot);
        assertThat(data.path("gatheringStatus").asString()).isEqualTo("EDITING");
        assertThat(data.path("draftRevision").asInt()).isEqualTo(1);
        assertThat(data.path("inviteLink").propertyNames()).containsExactlyInAnyOrder("version", "url");
        assertThat(data.path("inviteLink").path("version").asInt()).isEqualTo(1);

        Map<String, Object> gathering = gatherings.gathering(gatheringId);
        assertThat(gathering).containsEntry("host_member_id", me).containsEntry("time_slot_id", slot)
                .containsEntry("status", "EDITING").containsEntry("draft_revision", 1)
                .containsEntry("next_version", 1).containsEntry("created_at", saved)
                .containsEntry("closed_at", null);
        Map<String, Object> participant = gatherings.participant(gatheringId);
        assertThat(participant).containsEntry("member_id", me).containsEntry("time_slot_id", slot)
                .containsEntry("status", "JOINED").containsEntry("reconfirm_from_revision", 1)
                .containsEntry("joined_at", saved).containsEntry("left_at", null)
                .containsEntry("active_slot_id", slot);
        Map<String, Object> link = gatherings.link(gatheringId);
        assertThat(link).containsEntry("version", 1).containsEntry("status", "VALID")
                .containsEntry("issued_at", saved).containsEntry("ended_at", null)
                .containsEntry("active_gathering_id", gatheringId);

        // 공유 주소는 설정한 기준 주소로 만든다. 요청을 받은 주소(localhost:임의 포트)가 섞이지 않는다
        String token = (String) link.get("token");
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat(data.path("inviteLink").path("url").asString())
                .isEqualTo("http://localhost:8080/i/" + token)
                .doesNotContain(":" + port);

        assertThat(gatherings.gatheringCount(me)).isEqualTo(1);
        assertThat(gatherings.participantCount(me)).isEqualTo(1);
        assertThat(gatherings.linkCount(me)).isEqualTo(1);
        assertThat(activeGatheringIds(browser)).isEqualTo("[" + gatheringId + "]");
        // 14석이 확보된 회차 그대로다. 좌석·주문서·요청·예약·알림은 생성으로 바뀌지 않는다
        assertThat(rows.securedCount(slot)).isEqualTo(14);
        assertThat(gatherings.untouchedCounts()).isEqualTo(before);
    }

    @Test
    @DisplayName("같은 회차에서 다시 만들면 409와 본인의 기존 모임 ID를 받고, 마감이 지난 뒤에도 같다")
    void reportsExistingGathering() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        long me = login(browser, email("again"));
        at(DAY.atTime(16, 0));
        long created = create(browser, body(slot)).body().path("data").path("gatheringId").asLong();

        Result again = create(browser, body(slot));
        // 응답을 놓친 뒤 마감(17:00)이 지나 다시 눌러도 기존 모임을 안내한다
        at(DAY.atTime(18, 0));
        Result afterDeadline = create(browser, body(slot));

        for (Result result : new Result[] {again, afterDeadline}) {
            assertThat(result.status()).isEqualTo(409);
            assertThat(result.code()).isEqualTo("DUPLICATE_SLOT_PARTICIPATION");
            assertThat(result.body().propertyNames()).containsExactlyInAnyOrder(
                    "success", "code", "message", "errors", "timestamp", "details");
            assertThat(result.body().path("message").asString()).isEqualTo("같은 회차에 이미 참여 중인 모임이 있습니다.");
            assertThat(result.body().path("errors").isEmpty()).isTrue();
            assertThat(result.body().path("details").propertyNames()).containsExactly("conflictingGatheringId");
            assertThat(result.body().path("details").path("conflictingGatheringId").asLong()).isEqualTo(created);
        }
        assertThat(gatherings.gatheringCount(me)).isEqualTo(1);
        assertThat(gatherings.participantCount(me)).isEqualTo(1);
        assertThat(gatherings.linkCount(me)).isEqualTo(1);
        assertThat(activeGatheringIds(browser)).isEqualTo("[" + created + "]");
    }

    @Test
    @DisplayName("개점 전과 만석 회차에도 만들 수 있고, 마감 직후와 31일 뒤 회차는 422다")
    void appliesRequestWindowOnly() {
        long store = rows.targetStore();
        long evening = rows.slot(store, DAY.atTime(19, 0), 20, 0);
        long full = rows.slot(store, DAY.atTime(21, 0), 20, 20);
        long lastDay = rows.slot(store, DAY.plusDays(30).atTime(19, 0), 20, 0);
        long tooFar = rows.slot(store, DAY.plusDays(31).atTime(19, 0), 20, 0);
        BrowserSession early = newSession();
        login(early, email("early"));
        BrowserSession late = newSession();
        long lateMember = login(late, email("late"));

        // 09:30은 영업 전이라 매장 수락 요청은 못 하지만 모임은 만들 수 있다
        at(DAY.atTime(9, 30));
        assertThat(create(early, body(evening)).status()).isEqualTo(201);
        assertThat(create(early, body(full)).status()).isEqualTo(201);
        assertThat(create(early, body(lastDay)).status()).isEqualTo(201);
        assertThat(rows.securedCount(full)).isEqualTo(20);
        assertClosed(create(early, body(tooFar)));

        // 19시 회차의 마감은 17:00 정각이다. 1마이크로초 뒤는 거부한다
        clock.set(DAY.atTime(17, 0).plusNanos(1_000).atZone(SEOUL).toInstant());
        assertClosed(create(late, body(evening)));
        assertThat(gatherings.gatheringCount(lateMember)).isZero();
        at(DAY.atTime(17, 0));
        assertThat(create(late, body(evening)).status()).isEqualTo(201);
    }

    private long signup(BrowserSession browser, String address) {
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result result = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(result.status()).isEqualTo(201);
        return result.body().path("data").path("memberId").asLong();
    }

    // 가입 인증은 기본 시각(START)에서 끝낸 뒤 로그인하고, 로그인 뒤의 새 CSRF 토큰을 받는다
    private long login(BrowserSession browser, String address) {
        long id = signup(browser, address);
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
        return id;
    }

    private Result create(BrowserSession browser, String json) {
        return browser.postWithToken(PATH, json, browser.csrfToken());
    }

    private static String body(long slotId) {
        return "{\"timeSlotId\":" + slotId + "}";
    }

    private void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }

    private String activeGatheringIds(BrowserSession browser) {
        Result me = browser.get("/api/members/me");
        assertThat(me.status()).isEqualTo(200);
        return me.body().path("data").path("activeGatherings").findValuesAsString("gatheringId").toString();
    }

    private void assertError(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.code()).isEqualTo(code);
        assertThat(result.body().path("success").asBoolean()).isFalse();
        assertThat(result.body().has("details")).isFalse();
        assertThat(result.body().has("data")).isFalse();
    }

    private void assertInvalid(Result result, String field, String reason) {
        assertError(result, 400, "INVALID_INPUT");
        assertThat(result.body().path("message").asString()).isEqualTo("입력값을 확인해 주세요.");
        assertThat(result.body().path("errors").size()).isEqualTo(1);
        assertThat(result.body().path("errors").get(0).path("field").asString()).isEqualTo(field);
        assertThat(result.body().path("errors").get(0).path("reason").asString()).isEqualTo(reason);
    }

    private void assertClosed(Result result) {
        assertError(result, 422, "REQUEST_WINDOW_CLOSED");
        assertThat(result.body().path("message").asString()).isEqualTo("이 회차는 지금 모임을 만들거나 참여할 수 없습니다.");
        assertThat(result.body().path("errors").isEmpty()).isTrue();
    }
}

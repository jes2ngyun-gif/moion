package com.moion.timeslot.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.JsonNode;

// 실제 내장 서버의 가입·로그인과 회차 조회 API를 쓴다. 매장과 회차는 SQL로 준비한다.
class TimeSlotApiTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/time-slots";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final String ONE_DATE = "날짜를 하나만 입력해 주세요.";
    private static final String VALID_DATE = "YYYY-MM-DD 형식의 올바른 날짜를 입력해 주세요.";

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture rows;

    @BeforeEach
    void prepareRows() {
        rows = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
    }

    @AfterEach
    void removeRows() {
        rows.cleanUp();
    }

    @Test
    @DisplayName("쿠키 없음·익명·가입 직후·로그아웃한 쿠키는 날짜가 잘못돼도 401이다")
    void requiresLogin() {
        rows.targetStore();
        BrowserSession browser = new BrowserSession(port);
        assertRequired(browser.get(PATH + "?date=wrong"));
        browser.fetchCsrf();
        assertRequired(browser.get(PATH + "?date=" + DAY));
        signup(browser, email("slot"));
        assertRequired(browser.get(PATH));

        assertThat(browser.login(email("slot"), PASSWORD).status()).isEqualTo(200);
        String loggedIn = browser.sessionId();
        browser.fetchCsrf();
        assertThat(browser.postWithToken("/api/auth/logout", null, browser.csrfToken()).status()).isEqualTo(200);
        assertRequired(browser.replay(PATH + "?date=" + DAY, loggedIn));
        assertRequired(browser.replay(PATH + "?date=wrong", loggedIn));
    }

    @Test
    @DisplayName("로그인 뒤 탈퇴로 바뀐 회원의 세션은 유효한 날짜여도 401이다")
    void rejectsWithdrawnMember() {
        rows.targetStore();
        BrowserSession browser = newSession();
        long me = login(browser, email("withdrawn"));
        at(DAY, 16, 0);
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", me);

        assertRequired(browser.get(PATH + "?date=" + DAY));
    }

    @Test
    @DisplayName("날짜 누락·빈 값·중복·형식 오류·없는 날짜는 400이고 date 필드 사유 1건을 담는다")
    void rejectsInvalidDates() {
        rows.targetStore();
        BrowserSession browser = newSession();
        login(browser, email("dates"));
        at(DAY, 16, 0);

        assertInvalid(browser.get(PATH), ONE_DATE);
        assertInvalid(browser.get(PATH + "?date="), ONE_DATE);
        assertInvalid(browser.get(PATH + "?date=2026-12-20&date=2026-12-20"), ONE_DATE);
        assertInvalid(browser.get(PATH + "?date=2026-2-03"), VALID_DATE);
        assertInvalid(browser.get(PATH + "?date=2026-02-29"), VALID_DATE);
        assertInvalid(browser.get(PATH + "?date=%202026-12-20"), VALID_DATE);
        assertInvalid(browser.get(PATH + "?date=2026-12-20%20"), VALID_DATE);
        assertInvalid(browser.get(PATH + "?date=2026-12-20T10:00"), VALID_DATE);
        assertInvalid(browser.get(PATH + "?date=0000-01-01"), VALID_DATE);
    }

    @Test
    @DisplayName("오늘과 30일 뒤는 200, 어제와 31일 뒤는 422이고 errors는 빈 배열이다")
    void limitsDateRange() {
        rows.targetStore();
        BrowserSession browser = newSession();
        login(browser, email("range"));
        at(DAY, 16, 0);

        assertOutOfRange(browser.get(PATH + "?date=" + DAY.minusDays(1)));
        assertThat(browser.get(PATH + "?date=" + DAY).status()).isEqualTo(200);
        assertThat(browser.get(PATH + "?date=" + DAY.plusDays(30)).status()).isEqualTo(200);
        assertOutOfRange(browser.get(PATH + "?date=" + DAY.plusDays(31)));
    }

    @Test
    @DisplayName("UTC 2026-12-19 15:00은 서울 12월 20일이므로 19일은 422, 20일은 200이다")
    void usesSeoulDate() {
        rows.targetStore();
        BrowserSession browser = newSession();
        login(browser, email("seoul"));
        clock.set(Instant.parse("2026-12-19T15:00:00Z"));

        assertOutOfRange(browser.get(PATH + "?date=2026-12-19"));
        assertThat(browser.get(PATH + "?date=2026-12-20").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("윤년 2028-02-29는 200, 2028-02-30은 400이다")
    void acceptsLeapDay() {
        rows.targetStore();
        BrowserSession browser = newSession();
        login(browser, email("leap"));
        at(LocalDate.of(2028, 2, 1), 12, 0);

        assertThat(browser.get(PATH + "?date=2028-02-29").status()).isEqualTo(200);
        assertInvalid(browser.get(PATH + "?date=2028-02-30"), VALID_DATE);
    }

    @Test
    @DisplayName("대상 매장의 그날 회차만 시작 순으로 9개 필드와 서울 오프셋으로 주고 캐시하지 않는다")
    void returnsDaySlotsInOrder() {
        long store = rows.targetStore();
        long evening = rows.slot(store, DAY.atTime(20, 0), 20, 0);
        long noon = rows.slot(store, DAY.atTime(12, 0), 20, 0);
        long six = rows.slot(store, DAY.atTime(18, 0), 20, 14);
        rows.slot(store, DAY.minusDays(1).atTime(19, 0), 20, 0);
        rows.slot(store, DAY.plusDays(1).atTime(19, 0), 20, 0);
        rows.slot(rows.otherStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        login(browser, email("list"));
        at(DAY, 16, 0);

        Result result = browser.get(PATH + "?date=" + DAY);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().propertyNames()).containsExactlyInAnyOrder("success", "code", "message", "data");
        assertThat(result.body().path("success").asBoolean()).isTrue();
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("message").asString()).isEqualTo("예약 회차를 조회했습니다.");
        JsonNode data = result.body().path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("date", "items");
        assertThat(data.path("date").asString()).isEqualTo("2026-12-20");
        JsonNode items = data.path("items");
        assertThat(items.size()).isEqualTo(3);

        // 12시 회차는 이미 시작해 마감됐어도 목록에 남는다
        assertItem(items.get(0), noon, "2026-12-20T12:00:00+09:00", "2026-12-20T13:30:00+09:00",
                20, "2026-12-19T22:00:00+09:00", false);
        // 정원 20석 중 14석 확보 → 6석. 16:00 정각은 18시 회차의 마감 시각이라 허용한다
        assertItem(items.get(1), six, "2026-12-20T18:00:00+09:00", "2026-12-20T19:30:00+09:00",
                6, "2026-12-20T16:00:00+09:00", true);
        assertItem(items.get(2), evening, "2026-12-20T20:00:00+09:00", "2026-12-20T21:30:00+09:00",
                20, "2026-12-20T18:00:00+09:00", true);
    }

    @Test
    @DisplayName("만석이어도 마감 전이면 true, 좌석이 남아도 마감 뒤면 false다")
    void judgesTimeApartFromSeats() {
        long store = rows.targetStore();
        long full = rows.slot(store, DAY.atTime(19, 0), 20, 20);
        BrowserSession browser = newSession();
        login(browser, email("seats"));

        at(DAY, 16, 0);
        JsonNode beforeDeadline = item(browser, DAY, full);
        assertThat(beforeDeadline.path("remainingSeats").asInt()).isZero();
        assertThat(beforeDeadline.path("requestableNow").asBoolean()).isTrue();

        jdbcTemplate.update("UPDATE time_slot SET secured_count = 14 WHERE id = ?", full);
        clock.set(DAY.atTime(17, 0, 1).atZone(SEOUL).toInstant());
        JsonNode afterDeadline = item(browser, DAY, full);
        assertThat(afterDeadline.path("remainingSeats").asInt()).isEqualTo(6);
        assertThat(afterDeadline.path("requestableNow").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("19시 회차는 09:30 불가, 11:00·17:00 가능, 17:00:01 불가, 시작 뒤에도 목록에 남는다")
    void followsOpeningAndDeadline() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        login(browser, email("hours"));

        assertRequestable(browser, DAY, slot, LocalTime.of(9, 30), false);
        assertRequestable(browser, DAY, slot, LocalTime.of(11, 0), true);
        assertRequestable(browser, DAY, slot, LocalTime.of(17, 0), true);
        assertRequestable(browser, DAY, slot, LocalTime.of(17, 0, 1), false);
        assertRequestable(browser, DAY, slot, LocalTime.of(19, 30), false);
    }

    @Test
    @DisplayName("다음 날 19시는 오늘 22:00까지, 다음 날 12시의 최종 마감은 오늘 22:00이고 당일 09:30도 불가다")
    void handlesNextDaySlots() {
        long store = rows.targetStore();
        LocalDate tomorrow = DAY.plusDays(1);
        long evening = rows.slot(store, tomorrow.atTime(19, 0), 20, 0);
        long noon = rows.slot(store, tomorrow.atTime(12, 0), 20, 0);
        BrowserSession browser = newSession();
        login(browser, email("next"));

        at(DAY, 22, 0);
        assertThat(item(browser, tomorrow, evening).path("requestableNow").asBoolean()).isTrue();
        JsonNode noonAtTen = item(browser, tomorrow, noon);
        assertThat(noonAtTen.path("lastRequestAt").asString()).isEqualTo("2026-12-20T22:00:00+09:00");
        assertThat(noonAtTen.path("requestableNow").asBoolean()).isTrue();

        clock.set(DAY.atTime(22, 0, 1).atZone(SEOUL).toInstant());
        assertThat(item(browser, tomorrow, evening).path("requestableNow").asBoolean()).isFalse();
        assertThat(item(browser, tomorrow, noon).path("requestableNow").asBoolean()).isFalse();
        assertThat(item(browser, tomorrow, evening).path("lastRequestAt").asString())
                .isEqualTo("2026-12-21T17:00:00+09:00");

        at(tomorrow, 9, 30);
        assertThat(item(browser, tomorrow, noon).path("requestableNow").asBoolean()).isFalse();
        at(tomorrow, 11, 0);
        assertThat(item(browser, tomorrow, evening).path("requestableNow").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("매장은 있고 그날 회차가 없으면 200과 빈 배열이다")
    void returnsEmptyItems() {
        rows.slot(rows.targetStore(), DAY.plusDays(1).atTime(19, 0), 20, 0);
        BrowserSession browser = newSession();
        login(browser, email("empty"));
        at(DAY, 16, 0);

        Result result = browser.get(PATH + "?date=" + DAY);

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.body().path("data").path("date").asString()).isEqualTo("2026-12-20");
        assertThat(result.body().path("data").path("items").isArray()).isTrue();
        assertThat(result.body().path("data").path("items").size()).isZero();
    }

    @Test
    @DisplayName("설정 매장이 없으면 빈 목록이 아니라 500이고 내부 사유를 응답에 싣지 않는다")
    void failsWhenStoreIsMissing() {
        BrowserSession browser = newSession();
        login(browser, email("no-store"));
        at(DAY, 16, 0);

        assertInternalError(browser.get(PATH + "?date=" + DAY));
    }

    @Test
    @DisplayName("회차가 없는 날에도 매장 영업시간이 잘못되면 500이다")
    void failsOnInvalidHours() {
        rows.targetStore(LocalTime.of(11, 0), LocalTime.of(11, 30));
        BrowserSession browser = newSession();
        login(browser, email("bad-hours"));
        at(DAY, 16, 0);

        assertInternalError(browser.get(PATH + "?date=" + DAY));
    }

    @Test
    @DisplayName("반복 조회는 확보 좌석과 예약을 바꾸지 않고, 커밋된 변경은 다음 조회에 보인다")
    void readsWithoutChangingState() {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 14);
        BrowserSession browser = newSession();
        login(browser, email("readonly"));
        at(DAY, 16, 0);
        Integer reservations = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservation", Integer.class);

        assertThat(item(browser, DAY, slot).path("remainingSeats").asInt()).isEqualTo(6);
        assertThat(item(browser, DAY, slot).path("remainingSeats").asInt()).isEqualTo(6);
        assertThat(rows.securedCount(slot)).isEqualTo(14);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reservation", Integer.class))
                .isEqualTo(reservations);

        jdbcTemplate.update("UPDATE time_slot SET secured_count = 20 WHERE id = ?", slot);
        assertThat(item(browser, DAY, slot).path("remainingSeats").asInt()).isZero();
    }

    private long signup(BrowserSession browser, String address) {
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result result = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(result.status()).isEqualTo(201);
        return result.body().path("data").path("memberId").asLong();
    }

    // 가입 인증은 기본 시각(START)에서 끝낸 뒤 로그인한다
    private long login(BrowserSession browser, String address) {
        long id = signup(browser, address);
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        return id;
    }

    private void at(LocalDate date, int hour, int minute) {
        clock.set(LocalDateTime.of(date, LocalTime.of(hour, minute)).atZone(SEOUL).toInstant());
    }

    private JsonNode item(BrowserSession browser, LocalDate date, long slotId) {
        Result result = browser.get(PATH + "?date=" + date);
        assertThat(result.status()).isEqualTo(200);
        for (JsonNode item : result.body().path("data").path("items")) {
            if (item.path("timeSlotId").asLong() == slotId) {
                return item;
            }
        }
        throw new AssertionError("회차 " + slotId + "가 목록에 없다");
    }

    private void assertRequestable(BrowserSession browser, LocalDate date, long slotId, LocalTime time,
                                   boolean expected) {
        clock.set(LocalDateTime.of(date, time).atZone(SEOUL).toInstant());
        assertThat(item(browser, date, slotId).path("requestableNow").asBoolean()).isEqualTo(expected);
    }

    private void assertItem(JsonNode item, long id, String startsAt, String endsAt, int remaining,
                            String lastRequestAt, boolean requestable) {
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("timeSlotId", "startsAt", "endsAt",
                "capacity", "remainingSeats", "minParty", "maxParty", "lastRequestAt", "requestableNow");
        assertThat(item.path("timeSlotId").isIntegralNumber()).isTrue();
        assertThat(item.path("timeSlotId").asLong()).isEqualTo(id);
        assertThat(item.path("startsAt").asString()).isEqualTo(startsAt);
        assertThat(item.path("endsAt").asString()).isEqualTo(endsAt);
        assertThat(item.path("capacity").isIntegralNumber()).isTrue();
        assertThat(item.path("capacity").asInt()).isEqualTo(20);
        assertThat(item.path("remainingSeats").isIntegralNumber()).isTrue();
        assertThat(item.path("remainingSeats").asInt()).isEqualTo(remaining);
        assertThat(item.path("minParty").asInt()).isEqualTo(2);
        assertThat(item.path("maxParty").asInt()).isEqualTo(8);
        assertThat(item.path("lastRequestAt").asString()).isEqualTo(lastRequestAt);
        assertThat(item.path("requestableNow").isBoolean()).isTrue();
        assertThat(item.path("requestableNow").asBoolean()).isEqualTo(requestable);
    }

    private void assertRequired(Result result) {
        assertError(result, 401, "AUTH_REQUIRED");
        assertThat(result.body().path("errors").size()).isZero();
    }

    private void assertOutOfRange(Result result) {
        assertError(result, 422, "DATE_OUT_OF_RANGE");
        assertThat(result.body().path("message").asString()).isEqualTo("오늘부터 30일 뒤까지의 날짜를 선택해 주세요.");
        assertThat(result.body().path("errors").size()).isZero();
    }

    private void assertInvalid(Result result, String reason) {
        assertError(result, 400, "INVALID_INPUT");
        JsonNode errors = result.body().path("errors");
        assertThat(errors.size()).isEqualTo(1);
        assertThat(errors.get(0).path("field").asString()).isEqualTo("date");
        assertThat(errors.get(0).path("reason").asString()).isEqualTo(reason);
    }

    private void assertInternalError(Result result) {
        assertError(result, 500, "INTERNAL_ERROR");
        assertThat(result.body().path("errors").size()).isZero();
        String body = result.body().toString();
        assertThat(body).doesNotContain("storeId", "SELECT", "time_slot", "영업시간", "IllegalState");
    }

    private void assertError(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.code()).isEqualTo(code);
        assertThat(result.body().path("success").asBoolean()).isFalse();
        assertThat(result.body().has("data")).isFalse();
        assertThat(result.body().path("errors").isArray()).isTrue();
        assertThat(result.body().path("timestamp").asString()).isNotBlank();
    }
}

package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.moion.gathering.support.StoreRequestTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

// 매장 수락 요청 한 건씩의 판정과 저장. 응답 뒤에 DB를 다시 읽어 확인한다
class StoreRequestApiTest extends StoreRequestTestSupport {

    @Test
    @DisplayName("CSRF 토큰이 헤더에 없으면 403, 로그인하지 않았거나 탈퇴했으면 401, 잘못된 입력은 400·415이고 저장하지 않는다")
    void checksCsrfLoginAndInput() {
        Party party = party("request-auth", 2, 2);
        confirmAll(party);
        BrowserSession browser = party.host().browser();
        String path = requestPath(party.id());
        String body = "{\"draftRevision\":3}";
        String before = requestState(party.id());

        assertError(browser.postWithToken(path, body, null), 403, "CSRF_INVALID");
        assertError(browser.postWithToken(path, body, "wrong"), 403, "CSRF_INVALID");
        assertError(browser.postWithParameterToken(path, body, browser.csrfToken()), 403, "CSRF_INVALID");
        BrowserSession anonymous = newSession();
        assertError(anonymous.postWithToken(path, body, null), 403, "CSRF_INVALID");
        assertError(anonymous.postWithToken(path, body, anonymous.csrfToken()), 401, "AUTH_REQUIRED");

        for (String wrongId : List.of("01", "0", "-1", "9223372036854775808", "abc")) {
            assertInvalid(browser.postWithToken(requestPath(wrongId), body, browser.csrfToken()), "gatheringId");
        }
        assertInvalid(browser.postWithToken(path, "{\"draftRevision\":\"3\"}", browser.csrfToken()), "draftRevision");
        assertInvalid(browser.postWithToken(path, "{\"draftRevision\":3,\"totalAmount\":1}", browser.csrfToken()),
                "totalAmount");
        // 주소에 붙인 버전은 본문을 대신하지 못한다
        assertInvalid(browser.postWithToken(path + "?draftRevision=3", "{}", browser.csrfToken()), "draftRevision");
        assertThat(browser.postWithToken(path, null, browser.csrfToken()).status()).isEqualTo(400);
        assertThat(browser.postWithContentType(path, body, "text/plain").status()).isEqualTo(415);

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", party.host().id());
        assertError(request(party.host(), party.id(), 3), 401, "AUTH_REQUIRED");
        assertThat(requestState(party.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 모임·무관한 회원·나간 회원·다른 매장 모임은 같은 404, 일반 참여자는 403이다. 이미 접수한 결과도 보여 주지 않는다")
    void hidesResultFromOthers() {
        Party party = party("request-hide", 3, 3);
        User stranger = user("request-hide-stranger");
        at(DAY.atTime(16, 0));
        confirmAll(party);
        assertThat(request(party.host(), party.id(), 4).status()).isEqualTo(201);
        String before = requestState(party.id());

        Result missing = request(party.host(), Long.MAX_VALUE, 4);
        assertError(missing, 404, "GATHERING_NOT_FOUND");
        assertSameNotFound(missing, request(stranger, party.id(), 4));
        Result guest = request(party.guest(1), party.id(), 4);
        assertError(guest, 403, "NOT_GATHERING_HOST");
        assertThat(guest.body().path("message").asString()).isEqualTo("예약자만 매장에 수락을 요청할 수 있습니다.");
        assertThat(requestState(party.id())).isEqualTo(before);

        rows.leave(party.id(), party.guest(1).id(), "LEFT");
        rows.leave(party.id(), party.guest(2).id(), "KICKED");
        assertSameNotFound(missing, request(party.guest(1), party.id(), 4));
        assertSameNotFound(missing, request(party.guest(2), party.id(), 4));
        rows.leave(party.id(), party.host().id(), "LEFT");
        assertSameNotFound(missing, request(party.host(), party.id(), 4));
    }

    @Test
    @DisplayName("6명이 확인한 100,000원을 접수하면 201이고 주문서·요청·업무함 1건씩과 전원의 알림이 같은 시각으로 남는다")
    void issuesOrderSheetOnce() {
        Party party = confirmedSix("request-first");
        at(DAY.atTime(16, 0, 0, 123_456_789));

        Result result = request(party.host(), party.id(), 7);

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.code()).isEqualTo("STORE_REQUEST_CREATED");
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().path("message").asString()).isEqualTo("매장에 수락을 요청했습니다.");
        JsonNode data = data(result);
        assertThat(data.propertyNames()).containsExactly("storeRequestId", "orderSheetId", "orderSheetVersion",
                "requestStatus", "requestedAt", "responseDeadline", "timeSlot", "visitorCount", "totalAmount");
        assertThat(data.path("requestStatus").asString()).isEqualTo("PENDING");
        assertThat(data.path("requestedAt").asString()).isEqualTo("2026-12-20T16:00:00.123456+09:00");
        assertThat(data.path("responseDeadline").asString()).isEqualTo("2026-12-20T17:00:00.123456+09:00");
        assertThat(data.path("timeSlot").toString()).isEqualTo("{\"timeSlotId\":" + slot
                + ",\"startsAt\":\"2026-12-20T19:00:00+09:00\",\"endsAt\":\"2026-12-20T20:30:00+09:00\"}");
        assertThat(data.path("visitorCount").asInt()).isEqualTo(6);
        assertThat(data.path("totalAmount").asLong()).isEqualTo(100_000);

        assertIssuedOnce(party);
        LocalDateTime now = DAY.atTime(16, 0, 0, 123_456_000);
        assertThat(sheets(party.id()).get(0)).containsEntry("id", data.path("orderSheetId").asLong())
                .containsEntry("version", 1).containsEntry("status", "VALID").containsEntry("confirmed_at", now);
        assertThat(requests(party.id()).get(0)).containsEntry("id", data.path("storeRequestId").asLong())
                .containsEntry("requested_at", now).containsEntry("response_deadline", now.plusMinutes(60));
        assertThat(events(party.id()).get(0)).containsEntry("recorded_at", now)
                .containsEntry("dedup_key", "STORE_REQUEST_CREATED:" + party.id() + ":7")
                .containsEntry("store_request_id", data.path("storeRequestId").asLong());
        assertThat(inbox(party.id()).get(0)).containsEntry("status", "OPEN").containsEntry("created_at", now);
        assertThat(notifications(party.id())).allSatisfy(row -> assertThat(row)
                .containsEntry("deadline_at", now.plusMinutes(60)).containsEntry("created_at", now)
                .containsEntry("read_at", null).containsEntry("summary",
                        "매장이 60분 안에 응답할 예정입니다. 응답 기한은 2026-12-20 17:00:00.123456입니다."));
    }

    @Test
    @DisplayName("두 품목의 합 = 주문서 총액 = 결제자별 금액의 합이고, 각 금액은 본인이 확인한 기록을 가리킨다")
    void linksAmountsToOwnConfirmation() {
        Party party = six("request-money");
        long side = rows.menu(configuredStoreId, "찌개", 10_000);
        put(party.host(), party.id(), party.meat(), 4, 7);
        put(party.guest(1), party.id(), side, 2, 8);
        confirmAll(party);

        assertThat(request(party.host(), party.id(), 9).status()).isEqualTo(201);

        assertThat(items(party.id())).extracting(row -> row.get("menu_name"), row -> row.get("unit_price"),
                        row -> row.get("quantity"), row -> row.get("line_amount"))
                .containsExactly(tuple("고기 1인분", 20_000L, 4, 80_000L),
                        tuple("찌개", 10_000L, 2, 20_000L));
        assertThat(payers(party.id())).hasSize(6).allSatisfy(row -> {
            boolean host = row.get("member_id").equals(party.host().id());
            assertThat(row).containsEntry("is_host", host).containsEntry("amount", host ? 16_670L : 16_666L)
                    .containsEntry("share_exclusion_consent_id", null);
        });
        assertEvidenceMatches(party.id());
    }

    @Test
    @DisplayName("접수하면 편집과 초대 링크가 닫히고 주문서 번호만 1 오른다. 버전, 장바구니, 확인 기록, 좌석은 그대로다")
    void locksEditingOnly() {
        Party party = confirmedSix("request-lock");
        String cartBefore = cart(party.id()) + evidence(party.id())
                + jdbcTemplate.queryForList("SELECT * FROM participant WHERE gathering_id = ?", party.id());

        assertThat(request(party.host(), party.id(), 7).status()).isEqualTo(201);

        assertThat(gatherings.gathering(party.id())).containsEntry("status", "EDIT_LOCKED")
                .containsEntry("draft_revision", 7).containsEntry("next_version", 2).containsEntry("closed_at", null);
        assertThat(gatherings.link(party.id())).containsEntry("status", "CLOSED_BY_CONFIRM")
                .containsEntry("ended_at", DAY.atTime(16, 0));
        assertThat(cart(party.id()) + evidence(party.id())
                + jdbcTemplate.queryForList("SELECT * FROM participant WHERE gathering_id = ?", party.id()))
                .isEqualTo(cartBefore);
        assertThat(slots.securedCount(slot)).isEqualTo(14);
        assertThat(notifications(party.id()).get(0)).containsEntry("summary",
                "매장이 60분 안에 응답할 예정입니다. 응답 기한은 2026-12-20 17:00:00입니다.");
    }

    @Test
    @DisplayName("같은 버전을 다시 보내면 시간이 지나고 메뉴가 바뀌어도 200과 처음 결과를 준다. 새로 저장하지 않는다")
    void replaysSameRequest() {
        Party party = confirmedSix("request-replay");
        Result first = request(party.host(), party.id(), 7);
        jdbcTemplate.update("UPDATE menu SET name = '새 이름', price = 99000, status = 'SOLD_OUT' WHERE id = ?",
                party.meat());
        jdbcTemplate.update("UPDATE notification SET read_at = ? WHERE recipient_member_id = ?",
                DAY.atTime(16, 5), party.host().id());
        String before = requestState(party.id());
        at(DAY.atTime(23, 30));

        Result again = request(party.host(), party.id(), 7);

        assertThat(again.status()).isEqualTo(200);
        assertThat(again.code()).isEqualTo("STORE_REQUEST_ALREADY_CREATED");
        assertThat(again.cacheControl()).contains("no-store");
        assertThat(again.body().path("message").asString()).isEqualTo("이미 접수한 매장 수락 요청입니다.");
        assertThat(data(again)).isEqualTo(data(first));
        assertThat(requestState(party.id())).isEqualTo(before);
        assertThat(items(party.id()).get(0)).containsEntry("menu_name", "고기 1인분").containsEntry("unit_price", 20_000L);
        // 다른 버전이면 새 요청이다. 버전이 틀렸다는 말보다 편집할 수 없다는 말을 먼저 한다
        assertError(request(party.host(), party.id(), 6), 409, "GATHERING_NOT_EDITABLE");
    }

    @Test
    @DisplayName("거절·철회·응답 만료 뒤에도 옛 버전은 옛 결과를 200으로 준다. 새 버전은 확인을 다시 받지 않고 다음 주문서로 접수한다")
    void keepsOldResultAfterReopen() {
        for (String ended : List.of("REJECTED", "CANCELED_BY_HOST", "EXPIRED")) {
            Party party = party("request-" + ended.toLowerCase().replace('_', '-'), 2, 2);
            confirmAll(party);
            JsonNode first = data(request(party.host(), party.id(), 3));
            endRequest(party.id(), ended);
            var link = gatherings.link(party.id());
            String before = requestState(party.id());

            Result old = request(party.host(), party.id(), 3);
            assertThat(old.status()).isEqualTo(200);
            assertThat(data(old).path("requestStatus").asString()).isEqualTo(ended);
            assertThat(data(old).path("storeRequestId")).isEqualTo(first.path("storeRequestId"));
            assertThat(data(old).path("requestedAt")).isEqualTo(first.path("requestedAt"));
            assertThat(requestState(party.id())).isEqualTo(before);

            Result next = request(party.host(), party.id(), 4);
            assertThat(next.status()).isEqualTo(201);
            assertThat(data(next).path("orderSheetVersion").asInt()).isEqualTo(2);
            assertThat(confirmations(party.id())).hasSize(2);
            assertThat(gatherings.link(party.id())).isEqualTo(link);
            assertThat(gatherings.gathering(party.id())).containsEntry("draft_revision", 4)
                    .containsEntry("next_version", 3);
            assertThat(data(request(party.host(), party.id(), 3))).isEqualTo(data(old));
        }
    }

    @Test
    @DisplayName("결제 만료로 끝난 모임은 예약자에게 옛 결과만 보여 주고 새 요청은 409다. 모임 상세는 그대로 404다")
    void replaysOnlyForClosedGathering() {
        Party party = party("request-closed", 2, 2);
        confirmAll(party);
        JsonNode first = data(request(party.host(), party.id(), 3));
        accept(party.id());
        assertThat(data(request(party.host(), party.id(), 3)).path("requestStatus").asString()).isEqualTo("ACCEPTED");
        expirePayment(party.id());

        Result old = request(party.host(), party.id(), 3);
        assertThat(old.status()).isEqualTo(200);
        assertThat(data(old).path("requestStatus").asString()).isEqualTo("ACCEPTED");
        assertThat(data(old).path("orderSheetId")).isEqualTo(first.path("orderSheetId"));
        assertError(request(party.host(), party.id(), 4), 409, "GATHERING_NOT_EDITABLE");
        assertError(request(party.guest(1), party.id(), 3), 403, "NOT_GATHERING_HOST");
        assertThat(party.host().browser().get("/api/gatherings/" + party.id()).status()).isEqualTo(404);
    }

    @Test
    @DisplayName("편집 중인데 진행 중인 요청이나 예약이 남아 있으면 409, 유효한 주문서만 남아 있으면 500이다")
    void stopsWhenActiveRequestRemains() {
        Party party = party("request-active", 2, 2);
        long sheet = rows.orderSheet(party.id(), 1, slot, 2, 40_000);
        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");

        long storeRequest = rows.storeRequest(sheet, "PENDING");
        jdbcTemplate.update("UPDATE store_request SET response_deadline = '2026-12-01' WHERE id = ?", storeRequest);
        assertError(request(party.host(), party.id(), 99), 409, "ACTIVE_REQUEST_EXISTS");
        jdbcTemplate.update("UPDATE store_request SET result = 'ACCEPTED' WHERE id = ?", storeRequest);
        rows.reservation(storeRequest, sheet, 2);
        assertError(request(party.host(), party.id(), 3), 409, "ACTIVE_REQUEST_EXISTS");
        assertThat(events(party.id())).isEmpty();
    }

    @Test
    @DisplayName("버전이 하나라도 다르면 빈 장바구니나 미확인보다 먼저 409이고 알림도 보내지 않는다")
    void rejectsOldScreen() {
        Party party = party("request-stale", 2, 2);
        remove(party.host(), party.id(), party.meat(), 3);

        assertError(request(party.host(), party.id(), 3), 409, "DRAFT_REVISION_MISMATCH");
        assertError(request(party.host(), party.id(), 5), 409, "DRAFT_REVISION_MISMATCH");
        Result empty = request(party.host(), party.id(), 4);
        assertError(empty, 422, "EMPTY_CART");
        assertThat(empty.body().path("message").asString()).isEqualTo("장바구니가 비어 있습니다. 메뉴를 담은 뒤 다시 요청해 주세요.");
        assertThat(events(party.id())).isEmpty();
    }

    @Test
    @DisplayName("참여자가 같은 회차의 다른 진행 모임에 있으면 409와 이 모임의 회원 번호만 준다")
    void rejectsMemberInOtherGathering() {
        Party party = party("request-conflict", 3, 3);
        User otherHost = user("request-conflict-other");
        long other = create(otherHost, slot).gatheringId();
        confirmAll(party);
        for (User guest : List.of(party.guest(2), party.guest(1))) {
            rows.join(other, guest.id(), slot, DAY.atTime(16, 0), null);
        }
        String before = requestState(party.id());

        Result result = request(party.host(), party.id(), 4);

        assertError(result, 409, "DUPLICATE_SLOT_PARTICIPATION");
        assertThat(result.body().path("message").asString()).isEqualTo("같은 회차의 다른 모임에 참여 중인 사람이 있습니다.");
        assertThat(result.body().path("details").toString()).isEqualTo("{\"conflictingMemberIds\":["
                + party.guest(1).id() + "," + party.guest(2).id() + "]}");
        assertThat(requestState(party.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("낮 12시 회차는 전날 22시 정각까지 받고 1나노초만 지나도 거부한다. 안내하는 마지막 시각은 회차 목록과 같다")
    void followsRequestWindow() {
        slot = slots.slot(configuredStoreId, DAY.plusDays(1).atTime(12, 0), 20, 0);
        Party party = party("request-noon", 2, 2);
        confirmAll(party);
        String before = requestState(party.id());

        for (LocalDateTime late : List.of(DAY.atTime(22, 0, 0, 1), DAY.atTime(22, 0, 1),
                DAY.plusDays(1).atTime(9, 30))) {
            at(late);
            Result result = request(party.host(), party.id(), 3);
            assertError(result, 422, "REQUEST_WINDOW_CLOSED");
            assertThat(result.body().path("message").asString())
                    .isEqualTo("지금은 이 회차에 수락을 요청할 수 없습니다. 마지막 요청 가능 시각을 확인해 주세요.");
            assertThat(result.body().path("details").toString())
                    .isEqualTo("{\"lastRequestAt\":\"2026-12-20T22:00:00+09:00\"}");
        }
        assertThat(requestState(party.id())).isEqualTo(before);
        JsonNode list = party.host().browser().get("/api/time-slots?date=" + DAY.plusDays(1)).body();
        assertThat(list.toString()).contains("\"lastRequestAt\":\"2026-12-20T22:00:00+09:00\"");

        at(DAY.atTime(22, 0));
        Result last = request(party.host(), party.id(), 3);
        assertThat(last.status()).isEqualTo(201);
        assertThat(data(last).path("responseDeadline").asString()).isEqualTo("2026-12-20T23:00:00+09:00");
    }

    @Test
    @DisplayName("저녁 회차는 시작 120분 전 정각까지, 영업 시작 정각부터, 30일 뒤 회차까지 받는다. 시간과 인원이 모두 틀리면 시간을 먼저 알린다")
    void checksHoursAndDateBeforePartySize() {
        slot = slots.slot(configuredStoreId, DAY.atTime(18, 0), 20, 0);
        Party alone = party("request-evening", 1, 1);
        confirmAll(alone);

        // 혼자라 인원도 모자라다. 받을 수 있는 시각에는 인원 오류, 아닐 때는 시간 오류가 나온다
        assertRequestAt(alone, DAY.atTime(16, 0), "PARTY_SIZE_OUT_OF_RANGE");
        assertRequestAt(alone, DAY.atTime(16, 0, 1), "REQUEST_WINDOW_CLOSED");
        assertRequestAt(alone, DAY.atTime(11, 0), "PARTY_SIZE_OUT_OF_RANGE");
        assertRequestAt(alone, DAY.atTime(10, 59, 59), "REQUEST_WINDOW_CLOSED");
        assertRequestAt(alone, DAY.minusDays(30).atTime(15, 0), "PARTY_SIZE_OUT_OF_RANGE");
        assertRequestAt(alone, DAY.minusDays(31).atTime(15, 0), "REQUEST_WINDOW_CLOSED");
    }

    @Test
    @DisplayName("동반인까지 2명과 8명은 받고, 매장이 최대 인원을 7명으로 줄이면 8명은 거부한다. 좌석이 모두 찼어도 접수하고 좌석은 바꾸지 않는다")
    void countsCompanionsInPartySize() {
        jdbcTemplate.update("UPDATE time_slot SET secured_count = capacity WHERE id = ?", slot);
        Party two = party("request-two", 1, 1);
        assertThat(bring(two.host(), two.id(), 2, 0).status()).isEqualTo(200);
        confirmAll(two);
        assertThat(data(request(two.host(), two.id(), 3)).path("visitorCount").asInt()).isEqualTo(2);

        Party eight = party("request-eight", 2, 6);
        assertThat(bring(eight.guest(1), eight.id(), 3, 1, 1, 1, 1, 1, 1).status()).isEqualTo(200);
        confirmAll(eight);
        // 동반인은 8명까지만 등록된다. 그 뒤에 매장이 기준을 줄이면 접수할 때 걸린다
        jdbcTemplate.update("UPDATE store SET max_party = 7 WHERE id = ?", configuredStoreId);
        assertError(request(eight.host(), eight.id(), 4), 422, "PARTY_SIZE_OUT_OF_RANGE");
        jdbcTemplate.update("UPDATE store SET max_party = 8 WHERE id = ?", configuredStoreId);
        assertThat(data(request(eight.host(), eight.id(), 4)).path("visitorCount").asInt()).isEqualTo(8);
        assertThat(slots.securedCount(slot)).isEqualTo(20);
    }

    @Test
    @DisplayName("한 명이 동반인 7명의 몫까지 맡으면 방문 8명, 결제자 1명이다. 16,000원 메뉴 8개는 128,000원, 6개는 96,000원이다")
    void issuesOneShareForFamily() {
        for (int quantity : List.of(8, 6)) {
            User host = user("request-family-" + quantity);
            long gathering = create(host, slot).gatheringId();
            assertThat(bring(host, gathering, 1, 1, 1, 1, 1, 1, 1, 1).status()).isEqualTo(200);
            assertThat(put(host, gathering, meat(16_000), quantity, 2).status()).isEqualTo(200);
            confirmMine(host, gathering);
            long total = 16_000L * quantity;

            Result result = request(host, gathering, 3);

            assertThat(result.status()).isEqualTo(201);
            assertThat(data(result).path("visitorCount").asInt()).isEqualTo(8);
            assertThat(data(result).path("totalAmount").asLong()).isEqualTo(total);
            assertThat(sheets(gathering)).hasSize(1);
            assertThat(sheets(gathering).get(0)).containsEntry("visitor_count", 8).containsEntry("share_count", 8);
            assertThat(items(gathering)).hasSize(1);
            assertThat(items(gathering).get(0)).containsEntry("quantity", quantity).containsEntry("line_amount", total);
            assertThat(payers(gathering)).hasSize(1);
            assertThat(payers(gathering).get(0)).containsEntry("member_id", host.id())
                    .containsEntry("share_units", 8).containsEntry("amount", total);
            assertEvidenceMatches(gathering);
            // 동반인은 계정이 없어 알림도 한 건이다
            assertThat(recipients(gathering, CREATED)).containsExactly(host.id());
            assertThat(inbox(gathering)).hasSize(1);
        }
        assertThat(slots.securedCount(slot)).isEqualTo(14);
    }

    @Test
    @DisplayName("담은 뒤 판매 중지·선주문 제외·주류가 된 메뉴가 있으면 422와 그 메뉴를 알려 준다. 메뉴를 빼거나 알림을 보내지 않는다")
    void rejectsMenuNoLongerOrderable() {
        Party party = party("request-menu", 2, 2);
        String before = requestState(party.id());
        for (String change : List.of("status = 'SOLD_OUT'", "is_preorderable = FALSE",
                "is_preorderable = FALSE, is_alcohol = TRUE")) {
            jdbcTemplate.update("UPDATE menu SET " + change + " WHERE id = ?", party.meat());
            Result result = request(party.host(), party.id(), 3);
            assertError(result, 422, "MENU_NOT_PREORDERABLE");
            assertThat(result.body().path("message").asString())
                    .isEqualTo("선주문할 수 없는 메뉴가 있습니다. 장바구니에서 해당 메뉴를 확인해 주세요.");
            assertThat(result.body().path("details").toString()).isEqualTo(
                    "{\"unavailableMenus\":[{\"menuId\":" + party.meat() + ",\"name\":\"고기 1인분\"}]}");
            // 장바구니에 담을 때의 같은 오류 코드는 예전 문구 그대로이고 details가 없다
            Result adding = put(party.host(), party.id(), party.meat(), 2, 3);
            assertError(adding, 422, "MENU_NOT_PREORDERABLE");
            assertThat(adding.body().path("message").asString()).isEqualTo("선주문할 수 없는 메뉴입니다.");
            assertThat(adding.body().has("details")).isFalse();
            jdbcTemplate.update("""
                    UPDATE menu SET status = 'ON_SALE', is_preorderable = TRUE, is_alcohol = FALSE WHERE id = ?
                    """, party.meat());
        }
        assertThat(requestState(party.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("여러 메뉴가 품절되면 담은 순서와 관계없이 번호순으로 모두 알려 주고 정상 메뉴는 넣지 않는다. 예약자가 아니면 메뉴를 보여 주지 않는다")
    void listsEveryUnavailableMenu() {
        User stranger = user("request-menus-stranger");
        Party party = party("request-menus", 2, 2);
        long beef = rows.menu(configuredStoreId, "육회", 15_000);
        long noodle = rows.menu(configuredStoreId, "냉면", 8_000);
        // 담지 않은 품절 메뉴는 이 모임과 관계없다
        rows.menu(configuredStoreId, "담지 않은 메뉴", 5_000, true, false, "SOLD_OUT");
        assertThat(put(party.host(), party.id(), noodle, 1, 3).status()).isEqualTo(200);
        assertThat(put(party.host(), party.id(), beef, 1, 4).status()).isEqualTo(200);
        jdbcTemplate.update("UPDATE menu SET status = 'SOLD_OUT' WHERE id IN (?, ?)", beef, noodle);
        String before = requestState(party.id());

        Result result = request(party.host(), party.id(), 5);

        assertError(result, 422, "MENU_NOT_PREORDERABLE");
        assertThat(result.body().path("details").toString()).isEqualTo("{\"unavailableMenus\":[{\"menuId\":" + beef
                + ",\"name\":\"육회\"},{\"menuId\":" + noodle + ",\"name\":\"냉면\"}]}");
        Result guest = request(party.guest(1), party.id(), 5);
        assertError(guest, 403, "NOT_GATHERING_HOST");
        assertThat(guest.body().has("details")).isFalse();
        Result outside = request(stranger, party.id(), 5);
        assertError(outside, 404, "GATHERING_NOT_FOUND");
        assertThat(outside.body().has("details")).isFalse();
        assertThat(requestState(party.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("5원을 6명이 나누면 422와 0원인 5명을 알려 준다. 확인하지 않은 사람이 있어도 알림을 보내지 않는다")
    void rejectsZeroAmount() {
        Party party = six("request-low");
        jdbcTemplate.update("UPDATE menu SET price = 1 WHERE id = ?", party.meat());
        String before = requestState(party.id());

        Result result = request(party.host(), party.id(), 7);

        assertError(result, 422, "PAYER_AMOUNT_TOO_LOW");
        assertThat(result.body().path("message").asString()).isEqualTo("메뉴나 인원을 조정한 뒤 다시 요청해 주세요.");
        String guests = party.memberIds().subList(1, 6).stream().sorted().map(String::valueOf)
                .collect(Collectors.joining(","));
        assertThat(result.body().path("details").toString())
                .isEqualTo("{\"ineligibleMemberIds\":[" + guests + "],\"minimumChargeAmount\":null}");
        // 담긴 것이 0원뿐이면 빈 장바구니가 아니라 금액 문제다
        jdbcTemplate.update("UPDATE menu SET price = 0 WHERE id = ?", party.meat());
        assertThat(request(party.host(), party.id(), 7).body().path("details").path("ineligibleMemberIds").size())
                .isEqualTo(6);
        assertThat(requestState(party.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("6명 중 2명이 확인하지 않았으면 두 번 눌러도 409이고 그 두 사람에게 한 번씩만 알린다. 마저 확인하면 같은 버전으로 접수한다")
    void remindsOnlyMissingMembers() {
        Party party = six("request-missing");
        party.users().subList(0, 4).forEach(user -> confirmMine(user, party.id()));
        List<Long> missing = party.memberIds().subList(4, 6);
        String unchanged = cart(party.id()) + evidence(party.id()) + gatherings.gathering(party.id());

        Result first = request(party.host(), party.id(), 7);
        assertError(first, 409, "CONFIRMATION_INCOMPLETE");
        assertThat(first.body().has("details")).isFalse();
        assertThat(first.cacheControl()).contains("no-store");
        assertNothingIssued(party.id());
        assertThat(recipients(party.id(), REMINDED)).containsExactlyInAnyOrderElementsOf(missing);
        assertThat(notifications(party.id())).allSatisfy(row -> assertThat(row).containsEntry("deadline_at", null)
                .containsEntry("summary", "최종 확인 화면에서 내 결제 금액과 필요한 동의를 확인해 주세요."));
        assertThat(cart(party.id()) + evidence(party.id()) + gatherings.gathering(party.id())).isEqualTo(unchanged);

        // 읽은 표시와 처음 알린 시각은 다시 눌러도, 한 명이 확인한 뒤에도 그대로다
        jdbcTemplate.update("UPDATE notification SET read_at = ? WHERE recipient_member_id = ?",
                DAY.atTime(16, 1), missing.get(0));
        String reminders = events(party.id()) + "|" + notifications(party.id());
        at(DAY.atTime(16, 10));
        assertError(request(party.host(), party.id(), 7), 409, "CONFIRMATION_INCOMPLETE");
        confirmMine(party.guest(4), party.id());
        assertError(request(party.host(), party.id(), 7), 409, "CONFIRMATION_INCOMPLETE");
        assertThat(events(party.id()) + "|" + notifications(party.id())).isEqualTo(reminders);

        confirmMine(party.guest(5), party.id());
        assertThat(request(party.host(), party.id(), 7).status()).isEqualTo(201);
        assertThat(request(party.host(), party.id(), 7).status()).isEqualTo(200);
        assertIssuedOnce(party);
        assertThat(events(party.id())).hasSize(2);
        assertThat(notifications(party.id())).hasSize(8);
        assertThat(reminders).contains(notifications(party.id()).get(0).toString());
    }

    @Test
    @DisplayName("나중에 미확인이 된 사람만 추가로 알린다. 먼저 알린 사람의 알림과 사건 시각은 그대로다")
    void addsReminderForNewlyMissingMember() {
        Party party = party("request-added", 3, 3);
        confirmMine(party.host(), party.id());
        confirmMine(party.guest(1), party.id());
        assertError(request(party.host(), party.id(), 4), 409, "CONFIRMATION_INCOMPLETE");
        var firstEvent = events(party.id());
        var firstNotice = notifications(party.id());

        // 버전을 올리지 않고 재확인 기준만 올린 상태를 만들 수 없어, 확인 기록의 금액을 바꿔 미확인으로 만든다
        jdbcTemplate.update("UPDATE amount_confirmation SET amount = 1 WHERE gathering_id = ? AND member_id = ?",
                party.id(), party.guest(1).id());
        at(DAY.atTime(16, 10));
        assertError(request(party.host(), party.id(), 4), 409, "CONFIRMATION_INCOMPLETE");

        assertThat(events(party.id())).isEqualTo(firstEvent);
        assertThat(notifications(party.id())).hasSize(2).startsWith(firstNotice.get(0));
        assertThat(notifications(party.id()).get(1)).containsEntry("recipient_member_id", party.guest(1).id())
                .containsEntry("created_at", DAY.atTime(16, 10));
    }

    @Test
    @DisplayName("동반인 2명을 분담에서 빼면 방문 8명·6몫이고, 더 내는 4명의 동의만 주문서에 붙는다. 동의가 빠지면 409다")
    void linksConsentForExcludedCompanions() {
        Party party = party("request-exclude", 5, 6);
        User family = party.guest(2);
        assertThat(bring(family, party.id(), 6, 1, 0, 0).status()).isEqualTo(200);
        confirmAll(party);

        User agreed = party.guest(1);
        jdbcTemplate.update("UPDATE share_exclusion_consent SET before_amount = 1 WHERE gathering_id = ? "
                + "AND member_id = ?", party.id(), agreed.id());
        assertError(request(party.host(), party.id(), 7), 409, "CONFIRMATION_INCOMPLETE");
        assertThat(recipients(party.id(), REMINDED)).containsExactly(agreed.id());
        jdbcTemplate.update("UPDATE share_exclusion_consent SET before_amount = 15000 WHERE gathering_id = ? "
                + "AND member_id = ?", party.id(), agreed.id());

        Result result = request(party.host(), party.id(), 7);

        assertThat(result.status()).isEqualTo(201);
        assertThat(sheets(party.id()).get(0)).containsEntry("visitor_count", 8).containsEntry("share_count", 6)
                .containsEntry("total_amount", 120_000L);
        assertThat(payers(party.id())).hasSize(5).allSatisfy(row -> {
            boolean withFamily = row.get("member_id").equals(family.id());
            assertThat(row).containsEntry("amount", withFamily ? 40_000L : 20_000L)
                    .containsEntry("share_units", withFamily ? 2 : 1);
            assertThat(row.get("share_exclusion_consent_id") == null).isEqualTo(withFamily);
        });
        assertEvidenceMatches(party.id());
        // 계정이 없는 동반인에게는 알림이 없다
        assertThat(recipients(party.id(), CREATED)).hasSize(5);
    }

    @Test
    @DisplayName("확인한 뒤 단가만 바뀌었으면 모두 미확인이라 409다. 예전 확인 기록은 고치지 않는다")
    void treatsChangedPriceAsUnconfirmed() {
        Party party = party("request-price", 2, 2);
        confirmAll(party);
        String evidence = evidence(party.id());
        jdbcTemplate.update("UPDATE menu SET price = 22000 WHERE id = ?", party.meat());

        assertError(request(party.host(), party.id(), 3), 409, "CONFIRMATION_INCOMPLETE");

        assertThat(recipients(party.id(), REMINDED)).hasSize(2);
        assertThat(evidence(party.id())).isEqualTo(evidence);
        assertNothingIssued(party.id());
    }

    @Test
    @DisplayName("저장된 데이터가 어긋나 있으면 500이고 주문서를 만들지 않는다. 내부 정보는 응답에 없다")
    void stopsOnBrokenData() {
        Party other = party("request-broken-other", 2, 2);
        confirmAll(other);
        long othersRequest = data(request(other.host(), other.id(), 3)).path("storeRequestId").asLong();
        Party party = party("request-broken", 2, 2);
        confirmAll(party);
        String before = requestState(party.id());

        // 접수 기록이 요청과 이어져 있지 않다
        long event = rows.event(CREATED, "STORE_REQUEST_CREATED:" + party.id() + ":3", party.id(), null);
        Result broken = request(party.host(), party.id(), 3);
        assertError(broken, 500, "INTERNAL_ERROR");
        assertThat(broken.body().toString()).doesNotContain("SELECT", "gatheringId", party.token());

        // 접수 기록이 다른 모임의 요청을 가리킨다. 남의 주문서를 보여 주지 않는다
        jdbcTemplate.update("""
                UPDATE business_event b JOIN store_request r ON r.id = ?
                SET b.store_request_id = r.id, b.recorded_at = r.requested_at WHERE b.id = ?
                """, othersRequest, event);
        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("DELETE FROM business_event WHERE id = ?", event);

        // 다음 주문서 번호를 더 올릴 수 없다
        jdbcTemplate.update("UPDATE gathering SET next_version = 2147483647 WHERE id = ?", party.id());
        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("UPDATE gathering SET next_version = 1 WHERE id = ?", party.id());

        // 참여자의 활성 회차가 비어 있다
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ? AND member_id = ?",
                party.id(), party.guest(1).id());
        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("UPDATE participant SET active_slot_id = time_slot_id WHERE gathering_id = ?", party.id());

        assertThat(requestState(party.id())).isEqualTo(before);
        assertThat(request(party.host(), party.id(), 3).status()).isEqualTo(201);
    }

    // 결제자마다 확인 기록의 모임·회원·회차·금액·몫이 같고, 붙어 있는 동의도 본인이 같은 버전에 한 것이다
    private void assertEvidenceMatches(long gatheringId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT o.total_amount,
                       (a.gathering_id = o.gathering_id AND a.member_id = p.member_id
                        AND a.time_slot_id = o.time_slot_id AND a.amount = p.amount
                        AND a.share_units = p.share_units AND a.full_refund_minutes_before = 60
                        AND a.cancel_penalty_rate = 15 AND a.noshow_penalty_rate = 20) AS own_confirmation,
                       (e.id IS NULL OR (e.gathering_id = o.gathering_id AND e.member_id = p.member_id
                        AND e.draft_revision = a.draft_revision AND e.after_amount = p.amount)) AS own_consent,
                       (SELECT SUM(i.line_amount) FROM order_sheet_item i WHERE i.order_sheet_id = o.id) AS item_sum,
                       (SELECT SUM(x.amount) FROM payer_share x WHERE x.order_sheet_id = o.id) AS payer_sum
                FROM payer_share p
                JOIN order_sheet o ON o.id = p.order_sheet_id
                JOIN amount_confirmation a ON a.id = p.amount_confirmation_id
                LEFT JOIN share_exclusion_consent e ON e.id = p.share_exclusion_consent_id
                WHERE o.gathering_id = ?
                """, gatheringId);
        assertThat(rows).isNotEmpty().allSatisfy(row -> {
            assertThat(((Number) row.get("own_confirmation")).intValue()).isEqualTo(1);
            assertThat(((Number) row.get("own_consent")).intValue()).isEqualTo(1);
            assertThat(((Number) row.get("item_sum")).longValue()).isEqualTo(row.get("total_amount"));
            assertThat(((Number) row.get("payer_sum")).longValue()).isEqualTo(row.get("total_amount"));
        });
    }

    private void assertRequestAt(Party party, LocalDateTime time, String code) {
        at(time);
        assertError(request(party.host(), party.id(), revision(party.id())), 422, code);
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
}

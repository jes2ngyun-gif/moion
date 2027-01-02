package com.moion.gathering.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

// 매장 수락 요청 테스트 공통. 모임, 참여, 장바구니, 금액 확인, 접수는 실제 API로 보낸다
// 매장의 응답과 만료는 아직 API가 없어 결과만 SQL로 만든다
public abstract class StoreRequestTestSupport extends CartItemTestSupport {

    protected static final String CREATED = "STORE_REQUEST_CREATED";
    protected static final String REMINDED = "CONFIRM_REQUESTED";

    protected Result request(User user, long gatheringId, int draftRevision) {
        return request(user.browser(), gatheringId, draftRevision);
    }

    protected Result request(BrowserSession browser, long gatheringId, int draftRevision) {
        return browser.postWithToken(requestPath(gatheringId), "{\"draftRevision\":" + draftRevision + "}",
                browser.csrfToken());
    }

    protected static String requestPath(Object gatheringId) {
        return "/api/gatherings/" + gatheringId + "/store-requests";
    }

    // 6명이 20,000원 메뉴 5개를 담은 모임. 버전은 7이고 아직 아무도 확인하지 않았다
    protected Party six(String prefix) {
        return party(prefix, 6, 5);
    }

    protected Party confirmedSix(String prefix) {
        Party party = six(prefix);
        confirmAll(party);
        return party;
    }

    // 첫 번째가 예약자다. 참여할 때마다 버전이 오르고 메뉴를 담으면서 한 번 더 오른다
    protected Party party(String prefix, int people, int quantity) {
        List<User> users = new ArrayList<>();
        for (int i = 0; i < people; i++) {
            users.add(user(prefix + "-" + i));
        }
        Invite invite = create(users.get(0), slot);
        for (User guest : users.subList(1, people)) {
            assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        }
        long meat = meat(20_000);
        assertThat(put(users.get(0), invite.gatheringId(), meat, quantity, people).status()).isEqualTo(200);
        return new Party(users, invite.gatheringId(), invite.token(), meat);
    }

    protected void confirmAll(Party party) {
        party.users().forEach(user -> confirmMine(user, party.id()));
    }

    // 본인의 최종 확인 화면에 나온 금액 그대로 확인하고, 필요하면 동의한다
    protected void confirmMine(User user, long gatheringId) {
        JsonNode screen = finalCheckData(user, gatheringId);
        Result result = confirmAmount(user, gatheringId, screen.path("draftRevision").asInt(),
                screen.path("myAmount").asLong(), true);
        assertThat(result.status()).isIn(200, 201);
    }

    // 접수로 바뀔 수 있는 모든 행. 거부, 재전송, 롤백의 앞뒤를 통째로 비교한다
    protected String requestState(long gatheringId) {
        return fullState(gatheringId) + "|" + sheets(gatheringId) + "|" + items(gatheringId) + "|"
                + payers(gatheringId) + "|" + requests(gatheringId) + "|" + events(gatheringId) + "|"
                + notifications(gatheringId) + "|" + inbox(gatheringId) + "|" + leftoverCounts();
    }

    // 부모가 롤백되면 모임 번호로는 찾을 수 없는 행도 있다. 테이블 전체 건수로 남은 행이 없는지 본다
    private String leftoverCounts() {
        return jdbcTemplate.queryForObject("""
                SELECT CONCAT_WS('/', (SELECT COUNT(*) FROM order_sheet_item), (SELECT COUNT(*) FROM payer_share),
                    (SELECT COUNT(*) FROM business_event), (SELECT COUNT(*) FROM payment),
                    (SELECT COUNT(*) FROM refund))
                """, String.class);
    }

    protected List<Map<String, Object>> sheets(long gatheringId) {
        return jdbcTemplate.queryForList("SELECT * FROM order_sheet WHERE gathering_id = ? ORDER BY version",
                gatheringId);
    }

    protected List<Map<String, Object>> items(long gatheringId) {
        return bySheet("order_sheet_item", gatheringId);
    }

    protected List<Map<String, Object>> payers(long gatheringId) {
        return bySheet("payer_share", gatheringId);
    }

    protected List<Map<String, Object>> requests(long gatheringId) {
        return bySheet("store_request", gatheringId);
    }

    private List<Map<String, Object>> bySheet(String table, long gatheringId) {
        return jdbcTemplate.queryForList("SELECT * FROM " + table + " WHERE order_sheet_id IN "
                + "(SELECT id FROM order_sheet WHERE gathering_id = ?) ORDER BY id", gatheringId);
    }

    protected List<Map<String, Object>> events(long gatheringId) {
        return jdbcTemplate.queryForList("SELECT * FROM business_event WHERE gathering_id = ? ORDER BY id",
                gatheringId);
    }

    protected List<Map<String, Object>> notifications(long gatheringId) {
        return jdbcTemplate.queryForList("""
                SELECT * FROM notification
                WHERE source_type = 'EVENT' AND source_id IN (SELECT id FROM business_event WHERE gathering_id = ?)
                ORDER BY id
                """, gatheringId);
    }

    protected List<Long> recipients(long gatheringId, String type) {
        return notifications(gatheringId).stream().filter(row -> type.equals(row.get("notification_type")))
                .map(row -> (Long) row.get("recipient_member_id")).toList();
    }

    protected List<Map<String, Object>> inbox(long gatheringId) {
        return jdbcTemplate.queryForList("""
                SELECT * FROM store_inbox
                WHERE source_type = 'STORE_REQUEST' AND source_id IN
                    (SELECT r.id FROM store_request r JOIN order_sheet o ON o.id = r.order_sheet_id
                     WHERE o.gathering_id = ?)
                ORDER BY id
                """, gatheringId);
    }

    // 주문서 1장, 요청 1건, 업무함 1건, 접수 사건 1건, 참여자마다 접수 알림 1건
    protected void assertIssuedOnce(Party party) {
        long id = party.id();
        assertThat(sheets(id)).hasSize(1);
        assertThat(requests(id)).hasSize(1);
        assertThat(inbox(id)).hasSize(1);
        assertThat(events(id)).filteredOn(row -> CREATED.equals(row.get("event_type"))).hasSize(1);
        assertThat(recipients(id, CREATED)).containsExactlyInAnyOrderElementsOf(party.memberIds());
    }

    protected void assertNothingIssued(long gatheringId) {
        assertThat(sheets(gatheringId)).isEmpty();
        assertThat(recipients(gatheringId, CREATED)).isEmpty();
        assertThat(gatherings.gathering(gatheringId)).containsEntry("status", "EDITING")
                .containsEntry("next_version", 1);
        assertThat(gatherings.link(gatheringId)).containsEntry("status", "VALID");
    }

    protected static JsonNode data(Result result) {
        return result.body().path("data");
    }

    // 거절·철회·응답 만료: 주문서를 무효로 바꾸고 버전을 올려 편집으로 돌아온다
    protected void endRequest(long gatheringId, String result) {
        jdbcTemplate.update("""
                UPDATE store_request r JOIN order_sheet o ON o.id = r.order_sheet_id
                SET r.result = ?, r.responded_at = ?, o.status = 'VOIDED', o.voided_at = ?, o.void_reason = ?
                WHERE o.gathering_id = ? AND r.result = 'PENDING'
                """, result, DAY.atTime(16, 30), DAY.atTime(16, 30), result, gatheringId);
        closeInbox(gatheringId, "EXPIRED".equals(result) ? "EXPIRED" : "DONE");
        jdbcTemplate.update("UPDATE gathering SET status = 'EDITING', draft_revision = draft_revision + 1 WHERE id = ?",
                gatheringId);
    }

    protected void accept(long gatheringId) {
        jdbcTemplate.update("""
                UPDATE store_request r JOIN order_sheet o ON o.id = r.order_sheet_id
                SET r.result = 'ACCEPTED', r.responded_at = ? WHERE o.gathering_id = ? AND r.result = 'PENDING'
                """, DAY.atTime(16, 20), gatheringId);
        closeInbox(gatheringId, "DONE");
    }

    // 수락 뒤 결제 기한 만료: 모임이 끝나고 전원의 활성 회차가 풀린다. 나간 것으로 바꾸지는 않는다
    protected void expirePayment(long gatheringId) {
        jdbcTemplate.update("""
                UPDATE order_sheet SET status = 'VOIDED', voided_at = ?, void_reason = '결제 기한 만료'
                WHERE gathering_id = ? AND status = 'VALID'
                """, DAY.atTime(16, 50), gatheringId);
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = ? WHERE id = ?",
                DAY.atTime(16, 50), gatheringId);
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ?", gatheringId);
    }

    private void closeInbox(long gatheringId, String status) {
        jdbcTemplate.update("""
                UPDATE store_inbox SET status = ?, handled_at = ?
                WHERE source_type = 'STORE_REQUEST' AND status = 'OPEN' AND source_id IN
                    (SELECT r.id FROM store_request r JOIN order_sheet o ON o.id = r.order_sheet_id
                     WHERE o.gathering_id = ?)
                """, status, DAY.atTime(16, 30), gatheringId);
    }

    public record Party(List<User> users, long id, String token, long meat) {

        public User host() {
            return users.get(0);
        }

        public User guest(int index) {
            return users.get(index);
        }

        public List<Long> memberIds() {
            return users.stream().map(User::id).toList();
        }
    }
}

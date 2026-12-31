package com.moion.gathering.support;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import static org.assertj.core.api.Assertions.assertThat;
import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// 장바구니 편집 테스트 공통. 참여와 수량 지정, 삭제, 동반인 등록은 실제 API로 보내고, 메뉴와 기존 확인·동의 기록은 SQL로 준비한다
public abstract class CartItemTestSupport extends InviteJoinTestSupport {

    protected Result put(User user, long gatheringId, long menuId, int quantity, int draftRevision) {
        return put(user.browser(), gatheringId, menuId, quantity, draftRevision);
    }

    protected Result put(BrowserSession browser, long gatheringId, long menuId, int quantity, int draftRevision) {
        return browser.putWithToken(cartPath(gatheringId, menuId), body(quantity, draftRevision),
                browser.csrfToken());
    }

    protected Result remove(User user, long gatheringId, long menuId, int draftRevision) {
        return remove(user.browser(), gatheringId, menuId, draftRevision);
    }

    protected Result remove(BrowserSession browser, long gatheringId, long menuId, int draftRevision) {
        return browser.deleteWithToken(cartPath(gatheringId, menuId) + "?draftRevision=" + draftRevision,
                browser.csrfToken());
    }

    // 내 동반인 전체를 바꾼다. units를 비우면 모두 빠진다
    protected Result bring(User user, long gatheringId, int draftRevision, int... units) {
        return bring(user.browser(), gatheringId, draftRevision, units);
    }

    protected Result bring(BrowserSession browser, long gatheringId, int draftRevision, int... units) {
        return browser.putWithToken(companionPath(gatheringId), companionBody(draftRevision, units),
                browser.csrfToken());
    }

    protected static String companionPath(Object gatheringId) {
        return "/api/gatherings/" + gatheringId + "/participants/me/companions";
    }

    protected static String companionBody(int draftRevision, int... units) {
        String companions = IntStream.of(units).mapToObj(unit -> "{\"shareUnits\":" + unit + "}")
                .collect(Collectors.joining(","));
        return "{\"draftRevision\":" + draftRevision + ",\"companions\":[" + companions + "]}";
    }

    // 모임에 등록된 동반인 줄 전부. 번호까지 비교해 지웠다가 다시 넣지 않았는지 본다
    protected List<Map<String, Object>> companions(long gatheringId) {
        return jdbcTemplate.queryForList("""
                SELECT c.*, p.member_id FROM companion c JOIN participant p ON p.id = c.participant_id
                WHERE p.gathering_id = ? ORDER BY c.id
                """, gatheringId);
    }

    protected List<Map<String, Object>> companions(long gatheringId, User user) {
        return companions(gatheringId).stream().filter(row -> row.get("member_id").equals(user.id())).toList();
    }

    protected static String cartPath(Object gatheringId, Object menuId) {
        return "/api/gatherings/" + gatheringId + "/cart-items/" + menuId;
    }

    protected static String body(int quantity, int draftRevision) {
        return "{\"quantity\":" + quantity + ",\"draftRevision\":" + draftRevision + "}";
    }

    protected long meat(long price) {
        return rows.menu(configuredStoreId, "고기 1인분", price);
    }

    // 장바구니의 모든 줄. ID·수량·수정자·수정 시각까지 그대로인지 비교한다
    protected List<Map<String, Object>> cart(long gatheringId) {
        return jdbcTemplate.queryForList("SELECT * FROM cart_item WHERE gathering_id = ? ORDER BY id", gatheringId);
    }

    protected Map<String, Object> line(long gatheringId, long menuId) {
        return jdbcTemplate.queryForMap("SELECT * FROM cart_item WHERE gathering_id = ? AND menu_id = ?",
                gatheringId, menuId);
    }

    // 본인 금액 확인과 분담 제외 동의 기록
    protected String evidence(long gatheringId) {
        return confirmations(gatheringId) + "|" + consents(gatheringId);
    }

    // 거부된 요청의 앞뒤가 같아야 하는 값 전부
    protected String fullState(long gatheringId) {
        return state(gatheringId) + "|" + cart(gatheringId) + "|" + companions(gatheringId)
                + "|" + evidence(gatheringId);
    }

    protected void confirm(long gatheringId, long memberId, int draftRevision, long amount) {
        saveConfirmation(gatheringId, memberId, draftRevision, amount, 1);
        saveConsent(gatheringId, memberId, draftRevision, amount - 1, amount, "동반인 1명 분담 제외");
    }

    // 금액 확인만 저장한다. 회차는 이 테스트의 회차를 쓴다
    protected void saveConfirmation(long gatheringId, long memberId, int draftRevision, long amount, int shareUnits) {
        jdbcTemplate.update("""
                INSERT INTO amount_confirmation
                    (gathering_id, member_id, draft_revision, time_slot_id, amount, share_units,
                     full_refund_minutes_before, cancel_penalty_rate, noshow_penalty_rate, confirmed_at)
                VALUES (?, ?, ?, ?, ?, ?, 60, 15, 20, NOW(6))
                """, gatheringId, memberId, draftRevision, slot, amount, shareUnits);
    }

    protected void saveConsent(long gatheringId, long memberId, int draftRevision, long before, long after,
                               String reason) {
        jdbcTemplate.update("""
                INSERT INTO share_exclusion_consent
                    (gathering_id, member_id, draft_revision, before_amount, after_amount, reason, consented_at)
                VALUES (?, ?, ?, ?, ?, ?, NOW(6))
                """, gatheringId, memberId, draftRevision, before, after, reason);
    }

    // 화면에서 본 버전·금액으로 확인한다. 회차는 이 테스트의 회차다
    protected Result confirmAmount(User user, long gatheringId, int draftRevision, long amount, boolean agree) {
        return confirmAmount(user.browser(), gatheringId, draftRevision, amount, agree);
    }

    protected Result confirmAmount(BrowserSession browser, long gatheringId, int draftRevision, long amount,
                                   boolean agree) {
        return browser.postWithToken(confirmationPath(gatheringId),
                confirmationBody(draftRevision, slot, amount, true, agree), browser.csrfToken());
    }

    protected static String confirmationPath(Object gatheringId) {
        return "/api/gatherings/" + gatheringId + "/confirmations";
    }

    protected static String confirmationBody(int draftRevision, long slotId, long amount, boolean confirm,
                                             boolean agree) {
        return "{\"draftRevision\":" + draftRevision + ",\"timeSlotId\":" + slotId + ",\"amount\":" + amount
                + ",\"confirmAmount\":" + confirm + ",\"agreeToShareExclusion\":" + agree + "}";
    }

    protected static long confirmationId(Result result) {
        return result.body().path("data").path("amountConfirmationId").asLong();
    }

    protected List<Map<String, Object>> confirmations(long gatheringId) {
        return jdbcTemplate.queryForList("SELECT * FROM amount_confirmation WHERE gathering_id = ? ORDER BY id",
                gatheringId);
    }

    protected List<Map<String, Object>> consents(long gatheringId) {
        return jdbcTemplate.queryForList("SELECT * FROM share_exclusion_consent WHERE gathering_id = ? ORDER BY id",
                gatheringId);
    }

    protected Result finalCheck(User user, long gatheringId) {
        return user.browser().get("/api/gatherings/" + gatheringId + "/final-check");
    }

    protected JsonNode finalCheckData(User user, long gatheringId) {
        Result result = finalCheck(user, gatheringId);
        assertThat(result.status()).isEqualTo(200);
        return result.body().path("data");
    }

    protected boolean confirmed(User user, long gatheringId) {
        return finalCheckData(user, gatheringId).path("confirmed").asBoolean();
    }
}

package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

// 금액 확인과 분담 제외 동의 한 건씩의 판정과 저장. 동반인은 등록 API가 없어 SQL로 준비한다
class AmountConfirmationApiTest extends CartItemTestSupport {

    @Test
    @DisplayName("CSRF 토큰이 없으면 403, 로그인하지 않았거나 탈퇴했으면 401, 잘못된 입력은 400이고 저장하지 않는다")
    void checksCsrfLoginAndInput() {
        User host = user("confirm-auth-host");
        long gathering = create(host, slot).gatheringId();
        put(host, gathering, meat(20_000), 1, 1);
        BrowserSession browser = host.browser();
        String body = confirmationBody(2, slot, 20_000, true, false);
        String before = fullState(gathering);

        assertError(browser.postWithToken(confirmationPath(gathering), body, null), 403, "CSRF_INVALID");
        BrowserSession anonymous = newSession();
        assertError(anonymous.postWithToken(confirmationPath(gathering), body, anonymous.csrfToken()),
                401, "AUTH_REQUIRED");
        assertInvalid(browser.postWithToken(confirmationPath("01"), body, browser.csrfToken()), "gatheringId");
        assertInvalid(browser.postWithToken(confirmationPath(gathering),
                body.replace("20000", "\"20000\""), browser.csrfToken()), "amount");
        assertInvalid(browser.postWithToken(confirmationPath(gathering),
                body.replace("{", "{\"memberId\":1,"), browser.csrfToken()), "memberId");

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", host.id());
        assertError(confirmAmount(host, gathering, 2, 20_000, false), 401, "AUTH_REQUIRED");
        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 모임·무관한 계정·나간 회원·종료 모임은 같은 404이고, 메뉴를 확정한 모임은 버전이 틀려도 409 편집 불가다")
    void hidesGatheringFromOthersAndRejectsLocked() {
        User host = user("confirm-hide-host");
        User guest = user("confirm-hide-guest");
        User stranger = user("confirm-hide-stranger");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());

        Result missing = confirmAmount(host, Long.MAX_VALUE, 2, 0, false);
        assertSameNotFound(missing, confirmAmount(stranger, gathering, 2, 0, false));
        jdbcTemplate.update("UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", gathering);
        assertError(confirmAmount(guest, gathering, 1, 0, false), 409, "GATHERING_NOT_EDITABLE");
        rows.leave(gathering, guest.id(), "LEFT");
        assertSameNotFound(missing, confirmAmount(guest, gathering, 2, 0, false));
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertSameNotFound(missing, confirmAmount(host, gathering, 2, 0, false));
        assertThat(confirmations(gathering)).isEmpty();
    }

    @Test
    @DisplayName("처음 확인하면 201이고 금액과 환불 기준이 저장된다. 모임, 좌석, 알림과 다른 사람의 확인은 그대로다")
    void savesFirstConfirmation() {
        List<User> six = users("confirm-six", 6);
        User host = six.get(0);
        User guest = six.get(1);
        long gathering = gatheringOf(six);
        put(host, gathering, meat(20_000), 5, 6);
        at(DAY.atTime(16, 20));
        String before = state(gathering) + cart(gathering);

        Result result = confirmAmount(guest, gathering, 7, 16_666, false);

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().path("message").asString()).isEqualTo("금액을 확인했습니다.");
        assertThat(result.body().path("data").toString()).isEqualTo("{\"amountConfirmationId\":"
                + confirmationId(result) + ",\"shareExclusionConsentId\":null,\"draftRevision\":7,\"confirmed\":true}");
        assertThat(confirmations(gathering)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("id", confirmationId(result)).containsEntry("member_id", guest.id())
                .containsEntry("draft_revision", 7).containsEntry("time_slot_id", slot)
                .containsEntry("amount", 16_666L).containsEntry("share_units", 1)
                .containsEntry("full_refund_minutes_before", 60).containsEntry("cancel_penalty_rate", 15)
                .containsEntry("noshow_penalty_rate", 20).containsEntry("confirmed_at", DAY.atTime(16, 20)));
        assertThat(consents(gathering)).isEmpty();
        assertThat(state(gathering) + cart(gathering)).isEqualTo(before);
        assertThat(confirmed(guest, gathering)).isTrue();
        assertThat(confirmed(host, gathering)).isFalse();
    }

    @Test
    @DisplayName("버전·회차·금액 중 하나라도 화면과 다르면 409, 확인에 체크하지 않으면 422이고 저장하지 않는다")
    void rejectsStaleScreenAndUncheckedAmount() {
        User host = user("confirm-stale-host");
        long gathering = create(host, slot).gatheringId();
        put(host, gathering, meat(20_000), 1, 1);
        long otherSlot = slots.slot(configuredStoreId, DAY.atTime(20, 0), 20, 0);

        assertError(confirmAmount(host, gathering, 1, 20_000, false), 409, "DRAFT_REVISION_MISMATCH");
        assertError(confirmAmount(host, gathering, 3, 20_000, false), 409, "DRAFT_REVISION_MISMATCH");
        assertError(confirmAmount(host, gathering, 2, 19_999, false), 409, "DRAFT_REVISION_MISMATCH");
        assertError(confirmAmount(host, gathering, 2, 20_001, false), 409, "DRAFT_REVISION_MISMATCH");
        assertError(send(host, gathering, confirmationBody(2, otherSlot, 20_000, true, false)),
                409, "DRAFT_REVISION_MISMATCH");
        assertError(send(host, gathering, confirmationBody(2, slot, 20_000, false, true)),
                422, "CONFIRMATION_REQUIRED");
        // 금액이 다르면 체크 여부보다 먼저 알려 준다
        assertError(send(host, gathering, confirmationBody(2, slot, 19_999, false, false)),
                409, "DRAFT_REVISION_MISMATCH");
        assertThat(confirmations(gathering)).isEmpty();
    }

    @Test
    @DisplayName("다시 보내면 200과 기존 번호를 주고 확인 시각도 그대로다. 버전만 오른 뒤 새 버전으로 보내도 같다")
    void returnsExistingConfirmation() {
        User host = user("confirm-again-host");
        long gathering = create(host, slot).gatheringId();
        put(host, gathering, meat(20_000), 1, 1);
        Result first = confirmAmount(host, gathering, 2, 20_000, false);
        String saved = evidence(gathering);

        at(DAY.atTime(16, 40));
        Result again = confirmAmount(host, gathering, 2, 20_000, false);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().path("message").asString()).isEqualTo("이미 확인한 금액입니다.");
        assertThat(again.body().path("data")).isEqualTo(first.body().path("data"));

        // 매장 거절 뒤 편집으로 돌아오면 버전만 오른다. 옛 버전으로 보내면 이미 확인했어도 409다
        jdbcTemplate.update("UPDATE gathering SET draft_revision = 3 WHERE id = ?", gathering);
        assertError(confirmAmount(host, gathering, 2, 20_000, false), 409, "DRAFT_REVISION_MISMATCH");
        Result nextRevision = confirmAmount(host, gathering, 3, 20_000, false);
        assertThat(nextRevision.status()).isEqualTo(200);
        assertThat(confirmationId(nextRevision)).isEqualTo(confirmationId(first));
        assertThat(nextRevision.body().path("data").path("draftRevision").asInt()).isEqualTo(3);
        assertThat(evidence(gathering)).isEqualTo(saved);
    }

    @Test
    @DisplayName("금액이 바뀌었다 돌아오거나 나갔다 다시 참여하면 새로 확인해야 하고, 이전 기록은 그대로 남는다")
    void requiresNewConfirmationAfterChange() {
        User host = user("confirm-round-host");
        User guest = user("confirm-round-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        put(host, gathering, meat, 2, 2);
        Result first = confirmAmount(guest, gathering, 3, 20_000, false);
        var firstRow = confirmations(gathering).get(0);

        put(host, gathering, meat, 3, 3);
        put(host, gathering, meat, 2, 4);
        assertThat(confirmed(guest, gathering)).isFalse();
        Result second = confirmAmount(guest, gathering, 5, 20_000, false);
        assertThat(second.status()).isEqualTo(201);
        assertThat(confirmationId(second)).isNotEqualTo(confirmationId(first));

        rows.leave(gathering, guest.id(), "LEFT");
        assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        assertThat(confirmAmount(guest, gathering, 6, 20_000, false).status()).isEqualTo(201);
        assertThat(confirmations(gathering)).hasSize(3).first().isEqualTo(firstRow);
    }

    @Test
    @DisplayName("회차가 바뀌었다 돌아오면 금액이 같아도 새로 확인해야 한다")
    void requiresNewConfirmationAfterSlotChange() {
        User host = user("confirm-slot-host");
        long gathering = create(host, slot).gatheringId();
        put(host, gathering, meat(20_000), 1, 1);
        Result first = confirmAmount(host, gathering, 2, 20_000, false);

        // 회차 변경 API가 없어, 20시로 바꿨다(버전 3) 19시로 돌아온(버전 4) 결과만 SQL로 준비한다
        jdbcTemplate.update("UPDATE gathering SET draft_revision = 4 WHERE id = ?", gathering);
        jdbcTemplate.update("UPDATE participant SET reconfirm_from_revision = 4 WHERE gathering_id = ?", gathering);

        Result second = confirmAmount(host, gathering, 4, 20_000, false);
        assertThat(second.status()).isEqualTo(201);
        assertThat(confirmationId(second)).isNotEqualTo(confirmationId(first));
        assertThat(confirmations(gathering)).hasSize(2);
    }

    @Test
    @DisplayName("동반인 2명을 분담에서 빼면 더 내는 4명은 동의까지 해야 한다. 확인 5건, 동의 4건이 남는다")
    void savesConsentOnlyForMembersWhoPayMore() {
        List<User> five = users("confirm-exclude", 5);
        User guest = five.get(1);
        User withFamily = five.get(2);
        long gathering = gatheringOf(five);
        long family = (long) participation(gathering, withFamily.id()).get("id");
        rows.companion(family, 1);
        rows.companion(family, 0);
        rows.companion(family, 0);
        put(guest, gathering, meat(20_000), 6, 5);

        // 동의 필드를 빼거나 false로 보내면 금액 확인도 저장하지 않는다
        assertError(confirmAmount(guest, gathering, 6, 20_000, false), 422, "CONSENT_REQUIRED");
        assertError(send(guest, gathering, confirmationBody(6, slot, 20_000, true, false)
                .replace(",\"agreeToShareExclusion\":false", "")), 422, "CONSENT_REQUIRED");
        assertThat(evidence(gathering)).isEqualTo("[]|[]");

        for (User user : five) {
            Result result = confirmAmount(user, gathering, 6, user == withFamily ? 40_000 : 20_000, true);
            assertThat(result.status()).isEqualTo(201);
            // 덜 내게 된 사람은 동의를 보내도 동의 기록이 없다
            assertThat(result.body().path("data").path("shareExclusionConsentId").isNull())
                    .isEqualTo(user == withFamily);
            assertThat(confirmed(user, gathering)).isTrue();
        }
        assertThat(confirmations(gathering)).hasSize(5);
        assertThat(consents(gathering)).hasSize(4).allSatisfy(row -> assertThat(row)
                .containsEntry("draft_revision", 6).containsEntry("before_amount", 15_000L)
                .containsEntry("after_amount", 20_000L).containsEntry("reason", "동반인 2명 분담 제외")
                .containsEntry("consented_at", DAY.atTime(16, 0)));

        // 다시 보내면 확인과 동의 모두 기존 번호다
        String saved = evidence(gathering);
        Result again = confirmAmount(guest, gathering, 6, 20_000, true);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().path("data").path("shareExclusionConsentId").asLong())
                .isEqualTo(consents(gathering).stream().filter(row -> row.get("member_id").equals(guest.id()))
                        .findFirst().orElseThrow().get("id"));
        assertThat(evidence(gathering)).isEqualTo(saved);
    }

    @Test
    @DisplayName("같은 버전에 다른 내용의 확인이 남아 있으면 덮어쓰지 않고 멈춘다. 금액이 다르면 409, 동의만 없으면 500이다")
    void stopsWhenSavedRecordConflicts() {
        User host = user("confirm-conflict-host");
        User guest = user("confirm-conflict-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        put(host, gathering, meat, 2, 2);
        confirmAmount(host, gathering, 3, 20_000, false);

        // 버전을 올리지 않고 단가만 바꾼 비정상 상태
        jdbcTemplate.update("UPDATE menu SET price = 22000 WHERE id = ?", meat);
        String before = fullState(gathering);
        assertError(confirmAmount(host, gathering, 3, 20_000, false), 409, "DRAFT_REVISION_MISMATCH");
        assertError(confirmAmount(host, gathering, 3, 22_000, false), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(fullState(gathering)).isEqualTo(before);

        // 버전을 올리지 않고 분담에서 뺀 동반인만 넣은 비정상 상태: 3명 14,667원에서 2명 22,000원
        saveConfirmation(gathering, guest.id(), 3, 22_000, 1);
        rows.companion((long) participation(gathering, host.id()).get("id"), 0);
        before = fullState(gathering);
        assertError(confirmAmount(guest, gathering, 3, 22_000, true), 500, "INTERNAL_ERROR");
        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("0원도 본인이 본 금액과 같으면 확인할 수 있다. 결제할 수 있는 금액인지는 따로 알려 준다")
    void confirmsZeroAmount() {
        User host = user("confirm-zero-host");
        long gathering = create(host, slot).gatheringId();

        assertThat(confirmAmount(host, gathering, 1, 0, false).status()).isEqualTo(201);

        JsonNode data = finalCheckData(host, gathering);
        assertThat(data.path("confirmed").asBoolean()).isTrue();
        assertThat(data.path("myAmountEligible").asBoolean()).isFalse();
    }

    private Result send(User user, long gatheringId, String body) {
        return user.browser().postWithToken(confirmationPath(gatheringId), body, user.browser().csrfToken());
    }

    // 첫 번째가 예약자다
    private List<User> users(String prefix, int count) {
        List<User> users = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            users.add(user(prefix + "-" + i));
        }
        return users;
    }

    // 나머지는 순서대로 초대 링크로 참여한다. 끝나면 버전은 사람 수와 같다
    private long gatheringOf(List<User> users) {
        Invite invite = create(users.get(0), slot);
        for (User guest : users.subList(1, users.size())) {
            assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        }
        return invite.gatheringId();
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

package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession.Result;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

// 동의할 내용이 바뀌었다가 원래대로 돌아와도 옛 동의를 다시 쓰지 않는지 본다. 동반인은 SQL로 준비한다
class ReconfirmAfterRoundTripTest extends CartItemTestSupport {

    @Test
    @DisplayName("총액이 120,007원에서 120,008원이 됐다 돌아오면 낼 금액이 20,001원 그대로인 사람도 새로 동의해야 한다")
    void requiresNewConsentAfterQuantityRoundTrip() {
        Prepared ready = prepare("round-quantity");
        long gathering = ready.gathering();
        User guest = ready.six().get(1);
        long won = meat(1);
        put(guest, gathering, won, 1, 7);
        Result first = confirmAmount(guest, gathering, 8, 20_001, true);
        assertThat(first.status()).isEqualTo(201);
        String firstRecord = evidence(gathering);

        // 중간에는 아무도 확인하지 않는다
        put(ready.host(), gathering, won, 2, 8);
        assertReconfirmFrom(ready, 9);
        assertConsent(finalCheckData(guest, gathering), 120_008, 15_001);
        put(ready.host(), gathering, won, 1, 9);
        assertReconfirmFrom(ready, 10);

        assertConsent(finalCheckData(guest, gathering), 120_007, 15_000);
        assertThat(evidence(gathering)).isEqualTo(firstRecord);
        assertNewConsentRequired(ready, first, 10);
    }

    @Test
    @DisplayName("1원 메뉴를 담았다가 빼서 120,007원으로 돌아와도 새로 동의해야 하고, 예전 기록은 그대로 남는다")
    void requiresNewConsentAfterRemoval() {
        Prepared ready = prepare("round-removal");
        long gathering = ready.gathering();
        User guest = ready.six().get(1);
        put(ready.host(), gathering, meat(1), 1, 7);
        long won = meat(1);
        Result first = confirmAmount(guest, gathering, 8, 20_001, true);
        assertThat(first.status()).isEqualTo(201);

        put(ready.host(), gathering, won, 1, 8);
        assertReconfirmFrom(ready, 9);
        assertThat(remove(ready.host(), gathering, won, 9).status()).isEqualTo(200);
        assertReconfirmFrom(ready, 10);

        assertNewConsentRequired(ready, first, 10);
    }

    @Test
    @DisplayName("한 명이 들어와 3원 그대로인 예약자의 비교 금액이 2원에서 1원이 되면 예약자도 다시 동의해야 한다")
    void requiresNewConsentAfterJoin() {
        User host = user("round-join-host");
        User guest = user("round-join-guest");
        User late = user("round-join-late");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        excludeTwo(gathering, guest);
        put(host, gathering, meat(1), 5, 2);
        assertThat(confirmAmount(host, gathering, 3, 3, true).status()).isEqualTo(201);
        assertThat(confirmed(host, gathering)).isTrue();

        assertThat(join(late, invite.token()).status()).isEqualTo(201);

        JsonNode data = finalCheckData(host, gathering);
        assertThat(data.path("myAmount").asLong()).isEqualTo(3);
        assertThat(data.path("exclusionConsent").path("beforeAmount").asLong()).isEqualTo(1);
        assertThat(data.path("confirmed").asBoolean()).isFalse();
        for (User user : List.of(host, guest, late)) {
            assertThat(reconfirmFrom(gathering, user.id())).isEqualTo(4);
        }
    }

    // 6명이 120,006원을 담고, 예약자의 동반인 2명은 분담에서 뺀다. 버전은 7이다
    private Prepared prepare(String prefix) {
        List<User> six = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            six.add(user(prefix + "-" + i));
        }
        Invite invite = create(six.get(0), slot);
        for (User guest : six.subList(1, 6)) {
            assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        }
        excludeTwo(invite.gatheringId(), six.get(0));
        assertThat(put(six.get(0), invite.gatheringId(), meat(120_006), 1, 6).status()).isEqualTo(200);
        return new Prepared(six, invite.gatheringId());
    }

    private void excludeTwo(long gatheringId, User user) {
        long participant = (long) participation(gatheringId, user.id()).get("id");
        rows.companion(participant, 0);
        rows.companion(participant, 0);
    }

    private void assertReconfirmFrom(Prepared ready, int revision) {
        for (User user : ready.six()) {
            assertThat(reconfirmFrom(ready.gathering(), user.id())).isEqualTo(revision);
        }
    }

    private static void assertConsent(JsonNode data, long total, long before) {
        assertThat(data.path("totalAmount").asLong()).isEqualTo(total);
        assertThat(data.path("myAmount").asLong()).isEqualTo(20_001);
        assertThat(data.path("exclusionConsent").toString()).isEqualTo("{\"beforeAmount\":" + before
                + ",\"afterAmount\":20001,\"reason\":\"동반인 2명 분담 제외\"}");
        assertThat(data.path("confirmed").asBoolean()).isFalse();
    }

    // 동의 없이 보내면 422, 새로 동의하면 201과 새 번호, 다시 보내면 200과 같은 번호다
    private void assertNewConsentRequired(Prepared ready, Result first, int revision) {
        long gathering = ready.gathering();
        User guest = ready.six().get(1);
        assertThat(confirmed(guest, gathering)).isFalse();
        var oldConfirmation = confirmations(gathering).get(0);
        var oldConsent = consents(gathering).get(0);
        assertError(confirmAmount(guest, gathering, revision, 20_001, false), 422, "CONSENT_REQUIRED");

        Result second = confirmAmount(guest, gathering, revision, 20_001, true);
        assertThat(second.status()).isEqualTo(201);
        assertThat(confirmationId(second)).isNotEqualTo(confirmationId(first));
        Result again = confirmAmount(guest, gathering, revision, 20_001, true);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().path("data")).isEqualTo(second.body().path("data"));
        assertThat(confirmations(gathering)).hasSize(2).first().isEqualTo(oldConfirmation);
        assertThat(consents(gathering)).hasSize(2).first().isEqualTo(oldConsent);
    }

    private record Prepared(List<User> six, long gathering) {

        User host() {
            return six.get(0);
        }
    }
}

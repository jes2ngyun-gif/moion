package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession.Result;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

// 최종 확인 화면 조회 한 건씩의 판정과 응답. 금액 확인 API가 아직 없어 확인과 동의 기록은 SQL로 준비한다
class FinalCheckApiTest extends CartItemTestSupport {

    // 모든 참여자가 받는 16개 필드. 예약자만 participants와 ineligibleMemberIds를 더 받는다
    private static final String[] BASE_FIELDS = {"gatheringId", "draftRevision", "timeSlotId", "startsAt",
            "visitorCount", "shareCount", "totalAmount", "myCompanionCount", "myShareUnits", "myAmount", "confirmed",
            "exclusionConsent", "refundTerms", "notice", "myAmountEligible", "minimumChargeAmount"};

    @Test
    @DisplayName("CSRF 토큰 없이 조회한다. 로그인하지 않았거나 탈퇴한 회원은 401, 1 이상의 정수가 아닌 모임 번호는 400이다")
    void checksLoginAndPath() {
        User host = user("final-auth-host");
        long gathering = create(host, slot).gatheringId();

        assertError(newSession().get(finalPath(gathering)), 401, "AUTH_REQUIRED");
        for (String invalid : new String[] {"0", "-1", "+1", "01", "1.0", "abc", "9223372036854775808"}) {
            Result result = host.browser().get(finalPath(invalid));
            assertThat(result.status()).as(invalid).isEqualTo(400);
            assertThat(result.code()).isEqualTo("INVALID_INPUT");
            assertThat(result.body().path("errors").get(0).path("field").asString()).isEqualTo("gatheringId");
        }
        assertThat(finalCheck(host, gathering).status()).isEqualTo(200);

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", host.id());
        assertError(finalCheck(host, gathering), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("없는 모임·무관한 계정·나간 회원·종료 모임은 모두 같은 404이고, 참여 중이면 메뉴를 확정한 모임은 409다")
    void hidesGatheringFromOthersAndRejectsLocked() {
        User host = user("final-hide-host");
        User guest = user("final-hide-guest");
        User stranger = user("final-hide-stranger");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());

        Result missing = finalCheck(host, Long.MAX_VALUE);
        assertError(missing, 404, "GATHERING_NOT_FOUND");
        assertSameNotFound(missing, finalCheck(stranger, gathering));

        jdbcTemplate.update("UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", gathering);
        assertError(finalCheck(host, gathering), 409, "GATHERING_NOT_EDITABLE");
        assertError(finalCheck(guest, gathering), 409, "GATHERING_NOT_EDITABLE");
        assertSameNotFound(missing, finalCheck(stranger, gathering));
        rows.leave(gathering, guest.id(), "LEFT");
        assertSameNotFound(missing, finalCheck(guest, gathering));

        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertSameNotFound(missing, finalCheck(host, gathering));
    }

    @Test
    @DisplayName("100,000원을 6명이 나누면 예약자 16,670원, 나머지 16,666원이고 명단은 예약자에게만 있다")
    void showsAmountAndRefundTerms() {
        List<User> six = users("final-six", 6);
        User host = six.get(0);
        User guest = six.get(1);
        long gathering = gatheringOf(six);
        put(host, gathering, meat(20_000), 5, 6);

        Result result = finalCheck(guest, gathering);
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().path("message").asString()).isEqualTo("최종 확인 내용을 조회했습니다.");
        JsonNode mine = result.body().path("data");
        // 일반 참여자의 응답에는 예약자용 두 필드가 이름조차 없다
        assertThat(mine.propertyNames()).containsExactlyInAnyOrder(BASE_FIELDS);
        assertThat(mine.path("gatheringId").asLong()).isEqualTo(gathering);
        assertThat(mine.path("draftRevision").asInt()).isEqualTo(7);
        assertThat(mine.path("timeSlotId").asLong()).isEqualTo(slot);
        assertThat(mine.path("startsAt").asString()).isEqualTo("2026-12-20T19:00:00+09:00");
        assertThat(mine.path("visitorCount").asInt()).isEqualTo(6);
        assertThat(mine.path("shareCount").asInt()).isEqualTo(6);
        assertThat(mine.path("totalAmount").asLong()).isEqualTo(100_000);
        assertThat(mine.path("myCompanionCount").asInt()).isZero();
        assertThat(mine.path("myShareUnits").asInt()).isEqualTo(1);
        assertThat(mine.path("myAmount").asLong()).isEqualTo(16_666);
        assertThat(mine.path("confirmed").asBoolean()).isFalse();
        assertThat(mine.path("exclusionConsent").isNull()).isTrue();
        assertThat(mine.path("myAmountEligible").asBoolean()).isTrue();
        assertThat(mine.path("minimumChargeAmount").isNull()).isTrue();
        assertThat(mine.path("notice").asString()).isEqualTo("예약 확정 후 한 사람만 불참해도 그 사람의 결제만 "
                + "따로 취소할 수 없어요. 예약 전체 취소는 예약자만 신청할 수 있어요.");
        assertThat(mine.path("refundTerms").toString()).isEqualTo("{\"freeUntilMinutesBefore\":60,"
                + "\"latePenaltyPercent\":15,\"noShowPercent\":20,\"noShowPenalty\":3333,\"noShowRefund\":13333}");

        JsonNode hosts = finalCheckData(host, gathering);
        assertThat(hosts.propertyNames()).contains(BASE_FIELDS)
                .contains("participants", "ineligibleMemberIds").hasSize(18);
        assertThat(hosts.path("myAmount").asLong()).isEqualTo(16_670);
        assertThat(hosts.path("ineligibleMemberIds").isArray()).isTrue();
        assertThat(hosts.path("ineligibleMemberIds").isEmpty()).isTrue();
        assertThat(ids(hosts.path("participants"), "memberId"))
                .isEqualTo(six.stream().map(User::id).toList());
    }

    @Test
    @DisplayName("예약자는 본인을 포함한 명단에서 이름, 동반인 수, 확인 여부, 마이크로초까지의 참여 시각을 본다")
    void showsRosterToHost() {
        User host = user("final-roster-host");
        User guest = user("final-roster-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        rows.companion(participantId(gathering, guest), 1);
        put(host, gathering, meat(20_000), 3, 2);
        saveConfirmation(gathering, guest.id(), 3, 40_000, 2);
        jdbcTemplate.update("UPDATE participant SET joined_at = '2026-12-20 12:00:00.000001' WHERE id = ?",
                participantId(gathering, guest));

        JsonNode roster = finalCheckData(host, gathering).path("participants");
        assertThat(roster.size()).isEqualTo(2);
        assertThat(roster.get(0).path("memberId").asLong()).isEqualTo(host.id());
        assertThat(roster.get(0).path("companionCount").asInt()).isZero();
        assertThat(roster.get(0).path("confirmed").asBoolean()).isFalse();
        // 다른 사람의 금액이나 연락처는 없다
        assertThat(roster.get(1).toString()).isEqualTo("{\"memberId\":" + guest.id() + ",\"name\":\"회원\","
                + "\"companionCount\":1,\"confirmed\":true,\"joinedAt\":\"2026-12-20T12:00:00.000001+09:00\"}");
    }

    @Test
    @DisplayName("버전만 올라가면 확인이 유지되고, 금액이 바뀌었다 돌아오면 그 전의 확인은 되살아나지 않는다")
    void keepsConfirmationOnlyWhileUnchanged() {
        List<User> three = users("final-keep", 3);
        User host = three.get(0);
        User guest = three.get(1);
        long gathering = gatheringOf(three);
        long won = meat(1);
        put(host, gathering, meat(20_000), 3, 3);
        assertThat(confirmed(guest, gathering)).isFalse();
        saveConfirmation(gathering, host.id(), 4, 20_000, 1);
        saveConfirmation(gathering, guest.id(), 4, 20_000, 1);
        assertThat(confirmed(host, gathering)).isTrue();
        assertThat(confirmed(guest, gathering)).isTrue();

        // 1원이 늘면 나머지를 내는 예약자만 금액이 바뀐다
        put(host, gathering, won, 1, 4);
        assertThat(confirmed(host, gathering)).isFalse();
        assertThat(confirmed(guest, gathering)).isTrue();

        // 1원을 빼서 예약자의 금액이 20,000원으로 돌아와도 다시 확인해야 한다
        remove(host, gathering, won, 5);
        assertThat(finalCheckData(host, gathering).path("myAmount").asLong()).isEqualTo(20_000);
        assertThat(confirmed(host, gathering)).isFalse();
        assertThat(confirmed(guest, gathering)).isTrue();

        // 매장 거절 뒤 편집으로 돌아오면 버전만 오른다
        jdbcTemplate.update("UPDATE gathering SET draft_revision = draft_revision + 1 WHERE id = ?", gathering);
        assertThat(confirmed(guest, gathering)).isTrue();
        saveConfirmation(gathering, host.id(), 7, 20_000, 1);
        assertThat(confirmed(host, gathering)).isTrue();
        // 예약자가 더 나중 버전에서 확인해도 다른 사람의 확인은 그대로다
        assertThat(confirmed(guest, gathering)).isTrue();
    }

    @Test
    @DisplayName("나갔다가 다시 참여하거나 회차가 바뀌었다 돌아오면 그 전의 확인은 쓰지 않는다")
    void ignoresConfirmationBeforeRejoinOrSlotChange() {
        User host = user("final-old-host");
        User guest = user("final-old-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        put(host, gathering, meat(20_000), 2, 2);
        saveConfirmation(gathering, host.id(), 3, 20_000, 1);
        saveConfirmation(gathering, guest.id(), 3, 20_000, 1);
        assertThat(confirmed(guest, gathering)).isTrue();

        rows.leave(gathering, guest.id(), "LEFT");
        assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        assertThat(finalCheckData(guest, gathering).path("myAmount").asLong()).isEqualTo(20_000);
        assertThat(confirmed(guest, gathering)).isFalse();

        // 다른 회차에서 한 확인은 금액이 같아도 쓰지 않는다
        int now = revision(gathering);
        saveConfirmation(gathering, guest.id(), now, 20_000, 1);
        assertThat(confirmed(guest, gathering)).isTrue();
        long otherSlot = slots.slot(configuredStoreId, DAY.atTime(20, 0), 20, 0);
        jdbcTemplate.update("UPDATE amount_confirmation SET time_slot_id = ? WHERE gathering_id = ?",
                otherSlot, gathering);
        assertThat(confirmed(guest, gathering)).isFalse();

        // 회차를 바꾸면 전원의 기준이 오른다. 19시로 돌아와도 그 전의 확인은 쓰지 않는다
        jdbcTemplate.update("UPDATE amount_confirmation SET time_slot_id = ? WHERE gathering_id = ?",
                slot, gathering);
        jdbcTemplate.update("UPDATE gathering SET draft_revision = ? WHERE id = ?", now + 2, gathering);
        jdbcTemplate.update("UPDATE participant SET reconfirm_from_revision = ? WHERE gathering_id = ?",
                now + 2, gathering);
        assertThat(confirmed(guest, gathering)).isFalse();
    }

    @Test
    @DisplayName("나간 사람은 명단과 분담에서 빠지고, 같은 사람이 다른 모임에서 한 확인은 섞이지 않는다")
    void readsOnlyCurrentMembersOfThisGathering() {
        List<User> three = users("final-scope", 3);
        User host = three.get(0);
        User guest = three.get(1);
        long gathering = gatheringOf(three);
        put(host, gathering, meat(20_000), 3, 3);
        rows.leave(gathering, three.get(2).id(), "LEFT");

        // 다른 회차의 모임에서 버전과 금액까지 같은 확인을 남긴다
        long other = create(guest, slots.slot(configuredStoreId, DAY.atTime(20, 0), 20, 0)).gatheringId();
        saveConfirmation(other, guest.id(), 4, 30_000, 1);

        JsonNode data = finalCheckData(host, gathering);
        assertThat(data.path("visitorCount").asInt()).isEqualTo(2);
        assertThat(data.path("myAmount").asLong()).isEqualTo(30_000);
        assertThat(ids(data.path("participants"), "memberId")).containsExactly(host.id(), guest.id());
        assertThat(data.path("participants").get(1).path("confirmed").asBoolean()).isFalse();

        // 두 모임에 같은 버전의 확인이 있어도 이 모임의 것만 붙는다
        saveConfirmation(gathering, guest.id(), 4, 30_000, 1);
        assertThat(ids(finalCheckData(host, gathering).path("participants"), "memberId"))
                .containsExactly(host.id(), guest.id());
        assertThat(confirmed(guest, gathering)).isTrue();
    }

    @Test
    @DisplayName("동반인 3명 중 2명을 분담에서 빼면 더 내게 된 4명에게만 15,000원에서 20,000원과 이유를 보여 준다")
    void showsExclusionOnlyToMembersWhoPayMore() {
        List<User> five = users("final-exclude", 5);
        User host = five.get(0);
        User withFamily = five.get(2);
        long gathering = gatheringOf(five);
        long family = participantId(gathering, withFamily);
        rows.companion(family, 1);
        rows.companion(family, 0);
        rows.companion(family, 0);
        put(host, gathering, meat(20_000), 6, 5);

        for (User user : five) {
            JsonNode data = finalCheckData(user, gathering);
            assertThat(data.path("visitorCount").asInt()).isEqualTo(8);
            assertThat(data.path("shareCount").asInt()).isEqualTo(6);
            if (user == withFamily) {
                assertThat(data.path("myShareUnits").asInt()).isEqualTo(2);
                assertThat(data.path("myAmount").asLong()).isEqualTo(40_000);
                assertThat(data.path("exclusionConsent").isNull()).isTrue();
            } else {
                assertThat(data.path("myAmount").asLong()).isEqualTo(20_000);
                assertThat(data.path("exclusionConsent").toString()).isEqualTo(
                        "{\"beforeAmount\":15000,\"afterAmount\":20000,\"reason\":\"동반인 2명 분담 제외\"}");
            }
        }
        assertThat(finalCheckData(host, gathering).path("participants").get(2).path("companionCount").asInt())
                .isEqualTo(3);

        // 금액만 확인하고 분담 제외에 동의하지 않았으면 확인을 마친 것이 아니다
        User guest = five.get(1);
        saveConfirmation(gathering, guest.id(), 6, 20_000, 1);
        assertThat(confirmed(guest, gathering)).isFalse();
        saveConsent(gathering, guest.id(), 6, 15_000, 20_000, "동반인 1명 분담 제외");
        assertThat(confirmed(guest, gathering)).isFalse();
        jdbcTemplate.update("UPDATE share_exclusion_consent SET reason = '동반인 2명 분담 제외' WHERE gathering_id = ?",
                gathering);
        assertThat(confirmed(guest, gathering)).isTrue();
        // 다른 버전에서 한 동의를 이번 확인에 붙이지 않는다
        jdbcTemplate.update("UPDATE share_exclusion_consent SET draft_revision = 5 WHERE gathering_id = ?", gathering);
        assertThat(confirmed(guest, gathering)).isFalse();
    }

    private static String finalPath(Object gatheringId) {
        return "/api/gatherings/" + gatheringId + "/final-check";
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

    private long participantId(long gatheringId, User user) {
        return (long) participation(gatheringId, user.id()).get("id");
    }

    private static List<Long> ids(JsonNode array, String field) {
        List<Long> ids = new ArrayList<>();
        array.forEach(node -> ids.add(node.path(field).asLong()));
        return ids;
    }

    private static void assertSameNotFound(Result expected, Result actual) {
        assertError(actual, 404, "GATHERING_NOT_FOUND");
        assertThat(actual.body().path("message")).isEqualTo(expected.body().path("message"));
    }
}

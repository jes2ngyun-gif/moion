package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.service.InviteTokenGenerator;
import com.moion.gathering.support.GatheringDetailFixture;
import com.moion.gathering.support.GatheringFixture;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

// 모임과 초대 토큰은 실제 생성 API로 만든다. 아직 API가 없는 참여·차단·링크 교체는 SQL로 준비한다
@ExtendWith(OutputCaptureExtension.class)
class InvitePreviewApiTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/invites/";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final LocalDateTime JOINED = DAY.atTime(12, 0);

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture slots;
    private GatheringFixture gatherings;
    private GatheringDetailFixture rows;
    private long slot;

    @BeforeEach
    void prepareRows() {
        slots = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        gatherings = new GatheringFixture(jdbcTemplate);
        rows = new GatheringDetailFixture(jdbcTemplate);
        slot = slots.slot(slots.targetStore(), DAY.atTime(19, 0), 20, 14);
    }

    // 동반인·차단 -> 모임 -> 회차·매장 순서로 지운다. 회원은 상위 클래스가 마지막에 지운다
    @AfterEach
    void removeRows() {
        rows.cleanUp();
        gatherings.cleanUp();
        slots.cleanUp();
    }

    @Test
    @DisplayName("유효한 링크라도 로그인하지 않았거나 탈퇴한 회원은 401이다")
    void requiresLogin() {
        BrowserSession host = newSession();
        login(host, "preview-auth-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "preview-auth-guest");
        Invite invite = create(host, slot);

        assertError(newSession().get(PATH + invite.token()), 401, "AUTH_REQUIRED");
        assertThat(guest.get(PATH + invite.token()).status()).isEqualTo(200);

        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", guestId);
        assertError(guest.get(PATH + invite.token()), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("초대받은 회원은 참여하기 전에 6개 필드만 보고, 여러 번 열어도 아무것도 바뀌지 않으며 토큰이 남지 않는다")
    void showsMinimumWithoutChangingAnything(CapturedOutput output) {
        BrowserSession host = newSession();
        long hostId = login(host, "preview-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "preview-guest");
        Invite invite = create(host, slot);
        String before = state(invite.gatheringId());

        Result result = guest.get(PATH + invite.token());
        guest.get(PATH + invite.token());

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("message").asString()).isEqualTo("초대 링크를 확인했습니다.");
        assertThat(result.body().path("data").toString()).isEqualTo("{\"gatheringId\":" + invite.gatheringId()
                + ",\"timeSlotId\":" + slot + ",\"startsAt\":\"2026-12-20T19:00:00+09:00\""
                + ",\"visitorCount\":1,\"canJoin\":true,\"lastRequestAt\":\"2026-12-20T17:00:00+09:00\"}");

        assertThat(state(invite.gatheringId())).isEqualTo(before);
        assertThat(gatherings.participantCount(guestId)).isZero();
        assertThat(gatherings.linkCount(hostId)).isEqualTo(1);
        assertThat(slots.securedCount(slot)).isEqualTo(14);
        assertThat(result.body().toString()).doesNotContain(invite.token());
        assertThat(output.getAll()).doesNotContain(invite.token());
    }

    @Test
    @DisplayName("틀린 토큰, 대소문자가 다른 토큰, 교체·폐기·확정으로 닫힌 링크, 종료된 모임, 다른 매장은 모두 같은 404다")
    void hidesWhyInviteIsUnavailable() {
        BrowserSession host = newSession();
        login(host, "preview-closed-host");
        BrowserSession guest = newSession();
        login(guest, "preview-closed-guest");
        Invite invite = create(host, slot);
        String first = invite.token();

        Result unknown = guest.get(PATH + new InviteTokenGenerator().generate());
        assertError(unknown, 404, "INVITE_UNAVAILABLE");
        assertThat(unknown.body().path("message").asString()).isEqualTo("사용할 수 없는 초대 링크입니다.");
        assertSame404(guest.get(PATH + swapOneCase(first)), unknown);
        assertSame404(guest.get(PATH + first.substring(1)), unknown);
        assertSame404(guest.get(PATH + "%20" + first), unknown);

        // 다른 매장의 회차가 된 모임
        long store = jdbcTemplate.queryForObject("SELECT store_id FROM time_slot WHERE id = ?", Long.class, slot);
        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", slots.otherStore(), slot);
        assertSame404(guest.get(PATH + first), unknown);
        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", store, slot);
        assertThat(guest.get(PATH + first).status()).isEqualTo(200);

        // 재발급하면 옛 링크는 닫히고 새 링크만 열린다
        String second = new InviteTokenGenerator().generate();
        rows.closeLink(invite.gatheringId(), "REISSUED");
        rows.link(invite.gatheringId(), 2, second);
        assertSame404(guest.get(PATH + first), unknown);
        assertThat(guest.get(PATH + second).status()).isEqualTo(200);

        // 폐기한 뒤 옛 버전만 유효로 남은 잘못된 데이터라도 옛 링크를 열지 않는다
        rows.closeLink(invite.gatheringId(), "REVOKED");
        assertSame404(guest.get(PATH + second), unknown);
        jdbcTemplate.update("UPDATE invite_link SET status = 'VALID', ended_at = NULL WHERE token = ?", first);
        assertSame404(guest.get(PATH + first), unknown);
        jdbcTemplate.update("UPDATE invite_link SET status = 'REISSUED', ended_at = NOW(6) WHERE token = ?", first);

        String third = new InviteTokenGenerator().generate();
        rows.link(invite.gatheringId(), 3, third);
        assertThat(guest.get(PATH + third).status()).isEqualTo(200);
        // 링크 행은 유효하지만 모임이 편집 중이 아니다
        jdbcTemplate.update("UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", invite.gatheringId());
        assertSame404(guest.get(PATH + third), unknown);
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?",
                invite.gatheringId());
        assertSame404(guest.get(PATH + third), unknown);
        // 메뉴 확정으로 닫힌 링크는 매장이 거절해 편집으로 돌아와도 열리지 않는다
        jdbcTemplate.update("UPDATE gathering SET closed_at = NULL WHERE id = ?", invite.gatheringId());
        rows.lock(invite.gatheringId());
        rows.reopen(invite.gatheringId());
        assertSame404(guest.get(PATH + third), unknown);
    }

    @Test
    @DisplayName("차단된 회원에게는 차단됐다고 알리지 않고 같은 404이며, 차단을 풀면 다시 보인다")
    void hidesBlock() {
        BrowserSession host = newSession();
        long hostId = login(host, "preview-block-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "preview-block-guest");
        BrowserSession other = newSession();
        login(other, "preview-block-other");
        Invite invite = create(host, slot);
        Result unknown = guest.get(PATH + new InviteTokenGenerator().generate());

        long block = rows.block(invite.gatheringId(), guestId, hostId);
        assertSame404(guest.get(PATH + invite.token()), unknown);
        // 차단은 그 회원에게만 적용된다
        assertThat(other.get(PATH + invite.token()).status()).isEqualTo(200);

        rows.unblock(block);
        assertThat(preview(guest, invite).path("canJoin").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("참여 마감 17:00 정각까지 보이고 1마이크로초 뒤에는 404다")
    void closesAfterDeadline() {
        BrowserSession host = newSession();
        login(host, "preview-late-host");
        BrowserSession guest = newSession();
        login(guest, "preview-late-guest");
        Invite invite = create(host, slot);

        at(DAY.atTime(17, 0));
        assertThat(preview(guest, invite).path("canJoin").asBoolean()).isTrue();
        clock.set(DAY.atTime(17, 0).plusNanos(1_000).atZone(SEOUL).toInstant());
        assertError(guest.get(PATH + invite.token()), 404, "INVITE_UNAVAILABLE");
    }

    @Test
    @DisplayName("이미 참여 중이거나 같은 회차의 다른 모임에 속하면 canJoin만 false이고 어느 모임인지는 알려 주지 않는다")
    void disallowsMemberAlreadyInSlot() {
        BrowserSession host = newSession();
        login(host, "preview-dup-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "preview-dup-guest");
        BrowserSession otherHost = newSession();
        login(otherHost, "preview-dup-other");
        Invite invite = create(host, slot);
        Invite otherInvite = create(otherHost, slot);
        long nextSlot = slots.slot(configuredStoreId, DAY.atTime(21, 0), 20, 0);
        Invite nextInvite = create(otherHost, nextSlot);

        assertThat(preview(host, invite).path("canJoin").asBoolean()).isFalse();
        rows.join(otherInvite.gatheringId(), guestId, slot, JOINED);

        JsonNode data = preview(guest, invite);
        assertThat(data.path("canJoin").asBoolean()).isFalse();
        assertThat(data.size()).isEqualTo(6);
        assertThat(preview(guest, otherInvite).path("canJoin").asBoolean()).isFalse();
        // 다른 회차의 모임에는 참여할 수 있다
        assertThat(preview(guest, nextInvite).path("canJoin").asBoolean()).isTrue();

        // 그 모임에서 나가면 다시 참여할 수 있다
        rows.leave(otherInvite.gatheringId(), guestId, "LEFT");
        assertThat(preview(guest, invite).path("canJoin").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("0몫 동반인까지 8명이면 canJoin이 false다. 만석 회차나 영업 전이라는 이유로는 막지 않는다")
    void countsCompanionsButIgnoresSeats() {
        jdbcTemplate.update("UPDATE time_slot SET secured_count = capacity WHERE id = ?", slot);
        BrowserSession host = newSession();
        login(host, "preview-full-host");
        long friendId = login(newSession(), "preview-full-friend");
        BrowserSession guest = newSession();
        login(guest, "preview-full-guest");
        Invite invite = create(host, slot);
        long friendRow = rows.join(invite.gatheringId(), friendId, slot, JOINED);
        for (int i = 0; i < 5; i++) {
            rows.companion(friendRow, i % 2);
        }

        // 09:30은 매장이 열기 전이고 회차 좌석도 다 찼다. 예약자 1 + 친구 1 + 동반인 5 = 7명
        at(DAY.atTime(9, 30));
        JsonNode seven = preview(guest, invite);
        assertThat(seven.path("visitorCount").asInt()).isEqualTo(7);
        assertThat(seven.path("canJoin").asBoolean()).isTrue();

        rows.companion(friendRow, 0);
        JsonNode eight = preview(guest, invite);
        assertThat(eight.path("visitorCount").asInt()).isEqualTo(8);
        assertThat(eight.path("canJoin").asBoolean()).isFalse();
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

    // 회차 당일 16:00에 실제 API로 모임을 만들고 공유 주소에서 토큰을 꺼낸다
    private Invite create(BrowserSession host, long slotId) {
        at(DAY.atTime(16, 0));
        Result result = host.postWithToken("/api/gatherings", "{\"timeSlotId\":" + slotId + "}", host.csrfToken());
        assertThat(result.status()).isEqualTo(201);
        JsonNode data = result.body().path("data");
        String url = data.path("inviteLink").path("url").asString();
        return new Invite(rows.track(data.path("gatheringId").asLong()), url.substring(url.lastIndexOf('/') + 1));
    }

    private JsonNode preview(BrowserSession browser, Invite invite) {
        Result result = browser.get(PATH + invite.token());
        assertThat(result.status()).isEqualTo(200);
        return result.body().path("data");
    }

    private void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }

    // 첫 번째 영문자 하나만 대소문자를 바꾼다
    private static String swapOneCase(String token) {
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (Character.isLetter(c)) {
                char swapped = Character.isUpperCase(c) ? Character.toLowerCase(c) : Character.toUpperCase(c);
                return token.substring(0, i) + swapped + token.substring(i + 1);
            }
        }
        throw new IllegalStateException("영문자가 없는 토큰");
    }

    // 조회 전후가 같아야 하는 값: 모임·참여·링크 행과 좌석·주문서·알림 등
    private String state(long gatheringId) {
        return gatherings.gathering(gatheringId) + "|" + gatherings.participant(gatheringId) + "|"
                + gatherings.link(gatheringId) + "|" + gatherings.untouchedCounts();
    }

    private void assertError(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.code()).isEqualTo(code);
        assertThat(result.body().path("errors").isEmpty()).isTrue();
        assertThat(result.body().has("data")).isFalse();
    }

    // 시각을 뺀 나머지가 없는 토큰의 응답과 같아야 왜 못 쓰는지 드러나지 않는다
    private void assertSame404(Result result, Result unknown) {
        assertError(result, 404, "INVITE_UNAVAILABLE");
        assertThat(result.body().propertyNames()).isEqualTo(unknown.body().propertyNames());
        assertThat(result.body().path("message")).isEqualTo(unknown.body().path("message"));
    }

    private record Invite(long gatheringId, String token) {
    }
}

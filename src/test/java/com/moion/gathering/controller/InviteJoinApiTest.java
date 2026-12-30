package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.service.InviteTokenGenerator;
import com.moion.gathering.support.InviteJoinTestSupport;
import com.moion.member.support.BrowserSession.Result;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

// 요청 한 건씩의 판정과 저장 결과. 동시 요청과 롤백은 InviteJoinConcurrencyTest에서 본다
@ExtendWith(OutputCaptureExtension.class)
class InviteJoinApiTest extends InviteJoinTestSupport {

    @Test
    @DisplayName("CSRF 토큰이 없거나 틀리면 403이 먼저이고, 토큰이 맞아도 로그인하지 않았거나 탈퇴한 회원은 401이다")
    void requiresCsrfThenLogin() {
        User host = user("join-auth-host");
        User guest = user("join-auth-guest");
        Invite invite = create(host, slot);
        String before = state(invite.gatheringId());

        assertError(guest.browser().postWithToken(path(invite.token()), null, null), 403, "CSRF_INVALID");
        assertError(guest.browser().postWithToken(path(invite.token()), null, "wrong"), 403, "CSRF_INVALID");
        assertError(join(newSession(), invite.token()), 401, "AUTH_REQUIRED");
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", guest.id());
        assertError(join(guest, invite.token()), 401, "AUTH_REQUIRED");

        assertThat(state(invite.gatheringId())).isEqualTo(before);
    }

    @Test
    @DisplayName("처음 누르면 201로 한 명만 늘고, 다시 누르면 200으로 그대로다. 본문의 다른 회원 번호는 쓰이지 않는다")
    void joinsOnceAndAnswersRepeat(CapturedOutput output) {
        User host = user("join-host");
        User guest = user("join-guest");
        Invite invite = create(host, slot);
        String untouched = gatherings.untouchedCounts();
        Map<String, Object> link = gatherings.link(invite.gatheringId());

        Result first = guest.browser().postWithToken(path(invite.token()),
                "{\"memberId\":" + host.id() + "}", guest.browser().csrfToken());

        assertThat(first.status()).isEqualTo(201);
        assertThat(first.cacheControl()).contains("no-store");
        assertThat(first.body().path("message").asString()).isEqualTo("모임에 참여했습니다.");
        assertThat(first.body().path("data").toString()).isEqualTo("{\"gatheringId\":" + invite.gatheringId()
                + ",\"memberId\":" + guest.id()
                + ",\"participantStatus\":\"JOINED\",\"visitorCount\":2,\"draftRevision\":2}");
        assertThat(participation(invite.gatheringId(), guest.id()))
                .containsEntry("status", "JOINED").containsEntry("active_slot_id", slot)
                .containsEntry("reconfirm_from_revision", 2)
                .containsEntry("joined_at", DAY.atTime(16, 0));
        // 참여로 바뀌는 것은 참여자와 분담안(주문 내용) 버전뿐이다
        assertThat(gatherings.gathering(invite.gatheringId())).containsEntry("next_version", 1);
        assertThat(gatherings.link(invite.gatheringId())).isEqualTo(link);
        assertThat(gatherings.untouchedCounts()).isEqualTo(untouched);

        String joined = state(invite.gatheringId());
        at(DAY.atTime(16, 30));
        Result repeated = join(guest, invite.token());
        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.body().path("message").asString()).isEqualTo("이미 참여 중인 모임입니다.");
        assertThat(repeated.body().path("data")).isEqualTo(first.body().path("data"));
        // 예약자가 자기 링크를 눌러도 이미 참여 중이다
        assertThat(join(host, invite.token()).status()).isEqualTo(200);
        assertThat(state(invite.gatheringId())).isEqualTo(joined);
        assertThat(output.getAll()).doesNotContain(invite.token());
    }

    @Test
    @DisplayName("무효 링크 404, 차단 403, 편집 종료 409이고 참여 중이던 사람도 폐기된 링크로는 404다. 거부하면 아무것도 바뀌지 않는다")
    void rejectsByReason() {
        User host = user("join-reason-host");
        User guest = user("join-reason-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();

        long block = rows.block(gathering, guest.id(), host.id());
        String before = state(gathering);
        assertError(join(guest, new InviteTokenGenerator().generate()), 404, "INVITE_UNAVAILABLE");
        assertError(join(guest, invite.token().substring(1)), 404, "INVITE_UNAVAILABLE");
        assertError(join(guest, invite.token()), 403, "PARTICIPATION_BLOCKED");
        assertThat(state(gathering)).isEqualTo(before);
        rows.unblock(block);

        // 링크 행은 유효한데 모임이 편집 중이 아닌 경우와 종료된 경우
        jdbcTemplate.update("UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", gathering);
        assertError(join(guest, invite.token()), 409, "GATHERING_NOT_EDITABLE");
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertError(join(guest, invite.token()), 404, "INVITE_UNAVAILABLE");
        jdbcTemplate.update("UPDATE gathering SET status = 'EDITING', closed_at = NULL WHERE id = ?", gathering);

        // 다른 매장의 회차가 된 모임
        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", slots.otherStore(), slot);
        assertError(join(guest, invite.token()), 404, "INVITE_UNAVAILABLE");
        jdbcTemplate.update("UPDATE time_slot SET store_id = ? WHERE id = ?", configuredStoreId, slot);
        assertThat(state(gathering)).isEqualTo(before);

        // 재발급하면 옛 링크는 이미 참여 중인 예약자에게도 404다
        String second = new InviteTokenGenerator().generate();
        rows.closeLink(gathering, "REISSUED");
        rows.link(gathering, 2, second);
        assertError(join(host, invite.token()), 404, "INVITE_UNAVAILABLE");
        assertError(join(guest, invite.token()), 404, "INVITE_UNAVAILABLE");
        assertThat(join(guest, second).status()).isEqualTo(201);
    }

    @Test
    @DisplayName("낮 12시 회차는 전날 22:00 정각까지 201이고 1마이크로초 뒤에는 422다")
    void closesAtLastRequestTime() {
        long noon = slots.slot(configuredStoreId, DAY.plusDays(1).atTime(12, 0), 20, 0);
        User host = user("join-noon-host");
        User guest = user("join-noon-guest");
        User late = user("join-noon-late");
        Invite invite = create(host, noon);

        at(DAY.atTime(22, 0));
        assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        at(DAY.atTime(22, 0).plusNanos(1_000));
        assertError(join(late, invite.token()), 422, "REQUEST_WINDOW_CLOSED");
        assertThat(gatherings.participantCount(late.id())).isZero();
    }

    @Test
    @DisplayName("0몫 동반인까지 8명이 되면 새 참여는 422이고 이미 참여한 사람은 200이다. 만석 회차와 영업 전은 막지 않는다")
    void limitsVisitorsIncludingCompanions() {
        jdbcTemplate.update("UPDATE time_slot SET secured_count = capacity WHERE id = ?", slot);
        User host = user("join-full-host");
        User guest = user("join-full-guest");
        User late = user("join-full-late");
        Invite invite = create(host, slot);
        long hostRow = (long) participation(invite.gatheringId(), host.id()).get("id");
        for (int i = 0; i < 6; i++) {
            rows.companion(hostRow, i % 2);
        }

        // 예약자 1명 + 동반인 6명 = 7명. 마지막 한 자리에 들어간다
        at(DAY.atTime(9, 30));
        Result joined = join(guest, invite.token());
        assertThat(joined.status()).isEqualTo(201);
        assertThat(joined.body().path("data").path("visitorCount").asInt()).isEqualTo(8);

        assertError(join(late, invite.token()), 422, "PARTY_SIZE_OUT_OF_RANGE");
        assertThat(join(guest, invite.token()).status()).isEqualTo(200);
        assertThat(revision(invite.gatheringId())).isEqualTo(2);
    }

    @Test
    @DisplayName("같은 회차의 다른 모임에 있으면 409와 그 모임 번호다. 편집으로 돌아온 모임도 세고, 종료된 모임은 세지 않는다")
    void preventsSecondGatheringInSameSlot() {
        User host = user("join-dup-host");
        User otherHost = user("join-dup-other");
        User guest = user("join-dup-guest");
        Invite invite = create(host, slot);
        Invite other = create(otherHost, slot);
        long nextSlot = slots.slot(configuredStoreId, DAY.atTime(21, 0), 20, 0);
        Invite next = create(otherHost, nextSlot);
        assertThat(join(guest, other.token()).status()).isEqualTo(201);

        Result conflict = join(guest, invite.token());
        assertError(conflict, 409, "DUPLICATE_SLOT_PARTICIPATION");
        assertThat(conflict.body().path("details").toString())
                .isEqualTo("{\"conflictingGatheringId\":" + other.gatheringId() + "}");
        // 다른 회차의 모임에는 참여할 수 있다
        assertThat(join(guest, next.token()).status()).isEqualTo(201);

        // 메뉴를 확정했다가 매장이 거절해 편집으로 돌아온 모임
        rows.lock(other.gatheringId());
        rows.reopen(other.gatheringId());
        assertError(join(guest, invite.token()), 409, "DUPLICATE_SLOT_PARTICIPATION");

        // 결제 만료 등으로 종료되면 전원의 활성 회차가 풀린다
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ?",
                other.gatheringId());
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?",
                other.gatheringId());
        assertThat(join(guest, invite.token()).status()).isEqualTo(201);
    }

    @Test
    @DisplayName("나간 사람과 차단이 풀린 사람은 예전 참여 행으로 돌아오고, 옛 동반인과 금액 확인은 되살아나지 않는다")
    void reusesOldParticipation() {
        User host = user("join-again-host");
        User left = user("join-again-left");
        User kicked = user("join-again-kicked");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(left, invite.token());
        join(kicked, invite.token());
        long leftRow = (long) participation(gathering, left.id()).get("id");
        long kickedRow = (long) participation(gathering, kicked.id()).get("id");
        LocalDateTime firstJoined = (LocalDateTime) participation(gathering, left.id()).get("joined_at");
        rows.companion(leftRow, 1);
        confirm(gathering, left.id(), 3);
        rows.leave(gathering, left.id(), "LEFT");
        rows.leave(gathering, kicked.id(), "KICKED");
        long block = rows.block(gathering, kicked.id(), host.id());

        // 시계가 그대로여도 새 참여 시각은 이전보다 늦다
        Result again = join(left, invite.token());
        assertThat(again.status()).isEqualTo(201);
        assertThat(again.body().path("data").path("visitorCount").asInt()).isEqualTo(2);
        assertThat(participation(gathering, left.id()))
                .containsEntry("id", leftRow).containsEntry("status", "JOINED").containsEntry("left_at", null)
                .containsEntry("active_slot_id", slot).containsEntry("reconfirm_from_revision", 4)
                .containsEntry("joined_at", firstJoined.plusNanos(1_000));
        assertThat(count("SELECT COUNT(*) FROM companion WHERE participant_id = ?", leftRow)).isZero();
        // 확인 기록은 남지만 버전 3이라 재확인 기준 4보다 낮아 유효하지 않다
        assertThat(count("SELECT COUNT(*) FROM amount_confirmation WHERE gathering_id = ? AND draft_revision = 3",
                gathering)).isEqualTo(1);

        assertError(join(kicked, invite.token()), 403, "PARTICIPATION_BLOCKED");
        rows.unblock(block);
        assertThat(join(kicked, invite.token()).status()).isEqualTo(201);
        assertThat(participation(gathering, kicked.id()))
                .containsEntry("id", kickedRow).containsEntry("status", "JOINED")
                .containsEntry("reconfirm_from_revision", 5);
    }

    @Test
    @DisplayName("10,000원은 기존 3명 모두, 10원은 금액이 바뀐 2명만 재확인 기준이 올라간다")
    void requiresReconfirmOnlyForChangedAmount() {
        User host = user("join-share-host");
        User second = user("join-share-2");
        User third = user("join-share-3");
        User fourth = user("join-share-4");
        User fifth = user("join-share-5");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(second, invite.token());
        join(third, invite.token());
        // 장바구니가 비어 있을 때는 금액이 모두 0원이라 예약자의 기준이 그대로다
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(1);

        // [4, 3, 3] -> [4, 2, 2, 2]. 예약자만 그대로다(정수 나눗셈 검산용 금액)
        long menu = rows.menu(configuredStoreId, "검산 메뉴", 10);
        rows.cart(gathering, menu, 1, host.id());
        join(fourth, invite.token());
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(1);
        assertThat(reconfirmFrom(gathering, second.id())).isEqualTo(4);
        assertThat(reconfirmFrom(gathering, third.id())).isEqualTo(4);
        assertThat(reconfirmFrom(gathering, fourth.id())).isEqualTo(4);

        // [3,334, 3,333, 3,333] -> 2,500원씩. 세 명 모두 바뀐다
        rows.leave(gathering, fourth.id(), "LEFT");
        jdbcTemplate.update("UPDATE menu SET price = 10000 WHERE id = ?", menu);
        join(fifth, invite.token());
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(5);
        assertThat(reconfirmFrom(gathering, second.id())).isEqualTo(5);
        assertThat(reconfirmFrom(gathering, third.id())).isEqualTo(5);
        // 나간 사람의 기록은 건드리지 않는다
        assertThat(reconfirmFrom(gathering, fourth.id())).isEqualTo(4);
        assertThat(revision(gathering)).isEqualTo(5);
    }

    @Test
    @DisplayName("참여자의 회차가 모임과 다르거나 다른 매장 메뉴가 담긴 잘못된 데이터면 500이고 참여하지 않는다")
    void stopsOnBrokenData() {
        User host = user("join-broken-host");
        User guest = user("join-broken-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();

        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ?", gathering);
        assertError(join(guest, invite.token()), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("UPDATE participant SET active_slot_id = time_slot_id WHERE gathering_id = ?", gathering);

        long otherMenu = rows.menu(slots.otherStore(), "다른 매장 메뉴", 5_000);
        rows.cart(gathering, otherMenu, 1, host.id());
        assertError(join(guest, invite.token()), 500, "INTERNAL_ERROR");

        assertThat(gatherings.participantCount(guest.id())).isZero();
        assertThat(revision(gathering)).isEqualTo(1);
    }

    private void confirm(long gatheringId, long memberId, int draftRevision) {
        jdbcTemplate.update("""
                INSERT INTO amount_confirmation
                    (gathering_id, member_id, draft_revision, time_slot_id, amount, share_units,
                     full_refund_minutes_before, cancel_penalty_rate, noshow_penalty_rate, confirmed_at)
                VALUES (?, ?, ?, ?, 0, 1, 60, 15, 20, NOW(6))
                """, gatheringId, memberId, draftRevision, slot);
    }

    private int count(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Integer.class, args);
    }
}

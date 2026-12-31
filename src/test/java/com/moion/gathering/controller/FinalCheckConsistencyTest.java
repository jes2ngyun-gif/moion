package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession.Result;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

// 조회 도중 편집이 끼어들거나, 금액이 0원이거나, 데이터가 잘못된 경우. 조회의 순서만 제어하고 HTTP와 SQL은 실제 구현을 쓴다
class FinalCheckConsistencyTest extends CartItemTestSupport {

    @MockitoSpyBean
    private ParticipationRepository participations;

    @Test
    @DisplayName("조회 도중 수량 변경이 저장되면 진행 중인 응답은 버전·금액·확인이 모두 바뀌기 전, 다음 응답은 모두 바뀐 뒤다")
    void keepsOneSnapshotWhileCartChanges() throws Exception {
        User host = user("final-snapshot-host");
        User guest = user("final-snapshot-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long meat = meat(20_000);
        join(guest, invite.token());
        put(host, gathering, meat, 2, 2);
        saveConfirmation(gathering, guest.id(), 3, 20_000, 1);

        var reached = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        // 모임의 버전을 읽은 뒤, 명단과 금액을 읽기 직전에 조회만 멈춘다. 뒤이어 오는 수량 변경은 그대로 지나간다
        doAnswer(call -> {
            if (first.getAndSet(false)) {
                reached.countDown();
                if (!resume.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("수량 변경 대기 시간 초과");
                }
            }
            return call.callRealMethod();
        }).when(participations).findCurrentMembers(anyLong());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Result> pending = pool.submit(() -> finalCheck(guest, gathering));
            try {
                assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(put(host, gathering, meat, 3, 3).status()).isEqualTo(200);
            } finally {
                resume.countDown();
            }
            Result before = pending.get(10, TimeUnit.SECONDS);
            assertThat(before.status()).isEqualTo(200);
            assertShown(before.body().path("data"), 3, 20_000, true);
        }
        assertShown(finalCheckData(guest, gathering), 4, 30_000, false);
    }

    @Test
    @DisplayName("조회 도중 동반인이 바뀌면 진행 중인 응답은 버전·인원·몫·금액이 모두 바뀌기 전, 다음 응답은 모두 바뀐 뒤다")
    void keepsOneSnapshotWhileCompanionsChange() throws Exception {
        User host = user("final-companion-host");
        User guest = user("final-companion-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        put(host, gathering, meat(20_000), 3, 2);
        bring(guest, gathering, 3, 1);
        assertThat(confirmAmount(guest, gathering, 4, 40_000, false).status()).isEqualTo(201);

        var reached = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        // 명단까지 읽고 금액과 확인을 읽기 직전에 멈춘다
        doAnswer(call -> {
            Object current = call.callRealMethod();
            if (first.getAndSet(false)) {
                reached.countDown();
                if (!resume.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("동반인 변경 대기 시간 초과");
                }
            }
            return current;
        }).when(participations).findCurrentMembers(anyLong());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Result> pending = pool.submit(() -> finalCheck(guest, gathering));
            try {
                assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(bring(guest, gathering, 4, 1, 1, 0).status()).isEqualTo(200);
            } finally {
                resume.countDown();
            }
            JsonNode before = pending.get(10, TimeUnit.SECONDS).body().path("data");
            assertShown(before, 4, 40_000, true);
            assertCompanions(before, 3, 1, 2);
        }
        JsonNode after = finalCheckData(guest, gathering);
        assertShown(after, 5, 45_000, false);
        assertCompanions(after, 5, 3, 3);
    }

    @Test
    @DisplayName("장바구니가 비었으면 0원으로 조회되고, 5원을 6명이 나누면 0원인 5명만 결제할 수 없는 회원이다")
    void marksMembersWhoCannotPay() {
        List<User> six = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            six.add(user("final-zero-" + i));
        }
        User host = six.get(0);
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        List<Long> guestIds = new ArrayList<>();
        for (User guest : six.subList(1, 6)) {
            join(guest, invite.token());
            guestIds.add(guest.id());
        }

        JsonNode empty = finalCheckData(host, gathering);
        assertThat(empty.path("totalAmount").asLong()).isZero();
        assertThat(empty.path("myAmount").asLong()).isZero();
        assertThat(empty.path("myAmountEligible").asBoolean()).isFalse();
        assertThat(empty.path("refundTerms").path("noShowPenalty").asLong()).isZero();
        assertThat(empty.path("refundTerms").path("noShowRefund").asLong()).isZero();
        assertThat(empty.path("ineligibleMemberIds").size()).isEqualTo(6);

        put(host, gathering, meat(1), 5, 6);
        JsonNode hosts = finalCheckData(host, gathering);
        assertThat(hosts.path("myAmount").asLong()).isEqualTo(5);
        assertThat(hosts.path("myAmountEligible").asBoolean()).isTrue();
        List<Long> ineligible = new ArrayList<>();
        hosts.path("ineligibleMemberIds").forEach(id -> ineligible.add(id.asLong()));
        assertThat(ineligible).isEqualTo(guestIds);
        JsonNode guests = finalCheckData(six.get(1), gathering);
        assertThat(guests.path("myAmount").asLong()).isZero();
        assertThat(guests.path("myAmountEligible").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("메뉴를 더 담아 금액이 올라도 분담 제외 동의는 필요 없고, 여러 번 조회해도 저장된 값은 그대로다")
    void changesNothingWhenRead() {
        User host = user("final-read-host");
        User guest = user("final-read-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long meat = meat(20_000);
        join(guest, invite.token());
        put(host, gathering, meat, 2, 2);
        saveConfirmation(gathering, guest.id(), 3, 20_000, 1);
        put(host, gathering, meat, 3, 3);
        String before = fullState(gathering);

        for (int i = 0; i < 3; i++) {
            JsonNode data = finalCheckData(guest, gathering);
            assertThat(data.path("myAmount").asLong()).isEqualTo(30_000);
            assertThat(data.path("confirmed").asBoolean()).isFalse();
            assertThat(data.path("exclusionConsent").isNull()).isTrue();
            finalCheckData(host, gathering);
        }
        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("참여자의 회차가 모임과 다르거나 다른 매장의 메뉴가 담겨 있으면 일부만 계산하지 않고 500이다")
    void stopsOnBrokenData() {
        User host = user("final-broken-host");
        User guest = user("final-broken-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        put(host, gathering, meat(20_000), 2, 2);

        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ? AND member_id = ?",
                gathering, guest.id());
        assertError(finalCheck(host, gathering), 500, "INTERNAL_ERROR");
        jdbcTemplate.update("UPDATE participant SET active_slot_id = time_slot_id WHERE gathering_id = ?", gathering);
        assertThat(finalCheck(host, gathering).status()).isEqualTo(200);

        rows.cart(gathering, rows.menu(slots.otherStore(), "다른 매장 메뉴", 1_000), 1, host.id());
        assertError(finalCheck(host, gathering), 500, "INTERNAL_ERROR");
    }

    private static void assertShown(JsonNode data, int draftRevision, long myAmount, boolean confirmed) {
        assertThat(data.path("draftRevision").asInt()).isEqualTo(draftRevision);
        assertThat(data.path("myAmount").asLong()).isEqualTo(myAmount);
        assertThat(data.path("confirmed").asBoolean()).isEqualTo(confirmed);
    }

    private static void assertCompanions(JsonNode data, int visitorCount, int myCompanionCount, int myShareUnits) {
        assertThat(data.path("visitorCount").asInt()).isEqualTo(visitorCount);
        assertThat(data.path("myCompanionCount").asInt()).isEqualTo(myCompanionCount);
        assertThat(data.path("myShareUnits").asInt()).isEqualTo(myShareUnits);
    }
}

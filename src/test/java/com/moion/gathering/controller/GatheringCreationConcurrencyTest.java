package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.support.GatheringFixture;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

// 같은 회원이 두 브라우저에서 동시에 모임을 만드는 경합. HTTP 요청과 SQL은 실제 구현을 쓴다
class GatheringCreationConcurrencyTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/gatherings";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final int ROUNDS = 5;

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture rows;
    private GatheringFixture gatherings;

    @BeforeEach
    void prepareRows() {
        rows = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        gatherings = new GatheringFixture(jdbcTemplate);
    }

    @AfterEach
    void removeRows() {
        gatherings.cleanUp();
        rows.cleanUp();
    }

    @Test
    @DisplayName("같은 회원이 두 세션에서 같은 회차에 동시에 만들면 201과 409가 한 번씩이고 모임은 하나만 남는다")
    void createsOnlyOneForSameMemberAndSlot() throws Exception {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);

        for (int round = 0; round < ROUNDS; round++) {
            String address = email("race-" + round);
            clock.set(START);
            BrowserSession first = newSession();
            long me = signup(first, address);
            login(first, address);
            // 같은 계정으로 다른 브라우저에서도 로그인한다(동시 로그인 허용)
            BrowserSession second = newSession();
            login(second, address);
            clock.set(DAY.atTime(16, 0).atZone(SEOUL).toInstant());

            List<Result> results = createTogether(first, second, slot);

            List<Integer> statuses = results.stream().map(Result::status).sorted().toList();
            assertThat(statuses).containsExactly(201, 409);
            Result created = results.stream().filter(result -> result.status() == 201).findFirst().orElseThrow();
            Result conflict = results.stream().filter(result -> result.status() == 409).findFirst().orElseThrow();
            long gatheringId = created.body().path("data").path("gatheringId").asLong();
            assertThat(conflict.code()).isEqualTo("DUPLICATE_SLOT_PARTICIPATION");
            assertThat(conflict.body().path("details").path("conflictingGatheringId").asLong())
                    .isEqualTo(gatheringId);
            assertThat(first.get("/api/members/me").body().path("data").path("activeGatherings")
                    .findValuesAsString("gatheringId")).containsExactly(String.valueOf(gatheringId));
            // 자동 증가 번호의 연속성이 아니라 실제 남은 행 수를 본다
            assertThat(gatherings.gatheringCount(me)).isEqualTo(1);
            assertThat(gatherings.participantCount(me)).isEqualTo(1);
            assertThat(gatherings.linkCount(me)).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("다른 회원은 같은 회차에 각각 만들 수 있고, 같은 회원도 다른 회차에는 만들 수 있다")
    void allowsOtherMembersAndOtherSlots() throws Exception {
        long store = rows.targetStore();
        long slot = rows.slot(store, DAY.atTime(19, 0), 20, 0);
        long otherSlot = rows.slot(store, DAY.atTime(21, 0), 20, 0);
        BrowserSession alice = newSession();
        long aliceId = signup(alice, email("alice"));
        login(alice, email("alice"));
        BrowserSession bob = newSession();
        long bobId = signup(bob, email("bob"));
        login(bob, email("bob"));
        clock.set(DAY.atTime(16, 0).atZone(SEOUL).toInstant());

        List<Result> sameSlot = createTogether(alice, bob, slot);

        assertThat(sameSlot).allSatisfy(result -> assertThat(result.status()).isEqualTo(201));
        assertThat(sameSlot.get(0).body().path("data").path("gatheringId").asLong())
                .isNotEqualTo(sameSlot.get(1).body().path("data").path("gatheringId").asLong());
        assertThat(create(alice, otherSlot).status()).isEqualTo(201);
        assertThat(gatherings.gatheringCount(aliceId)).isEqualTo(2);
        assertThat(gatherings.participantCount(aliceId)).isEqualTo(2);
        assertThat(gatherings.gatheringCount(bobId)).isEqualTo(1);
    }

    // 두 요청이 같은 순간에 출발하도록 문을 하나 두고 함께 연다
    private List<Result> createTogether(BrowserSession first, BrowserSession second, long slot) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Result> a = pool.submit(() -> createWhenOpened(first, slot, ready, start));
            Future<Result> b = pool.submit(() -> createWhenOpened(second, slot, ready, start));
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }

    private Result createWhenOpened(BrowserSession browser, long slot, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("동시 출발 대기 시간 초과");
        }
        return create(browser, slot);
    }

    private Result create(BrowserSession browser, long slot) {
        return browser.postWithToken(PATH, "{\"timeSlotId\":" + slot + "}", browser.csrfToken());
    }

    private long signup(BrowserSession browser, String address) {
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result result = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(result.status()).isEqualTo(201);
        return result.body().path("data").path("memberId").asLong();
    }

    private void login(BrowserSession browser, String address) {
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
    }
}

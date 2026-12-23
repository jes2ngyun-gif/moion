package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.support.GatheringDetailFixture;
import com.moion.gathering.support.GatheringFixture;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 조회 도중의 순서만 제어한다. HTTP 요청과 SQL은 실제 구현을 쓴다
class GatheringDetailSnapshotTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/gatherings";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    @MockitoSpyBean
    private ParticipationRepository participations;

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture slots;
    private GatheringFixture gatherings;
    private GatheringDetailFixture rows;

    @BeforeEach
    void prepareRows() {
        slots = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        gatherings = new GatheringFixture(jdbcTemplate);
        rows = new GatheringDetailFixture(jdbcTemplate);
    }

    @AfterEach
    void removeRows() {
        rows.cleanUp();
        gatherings.cleanUp();
        slots.cleanUp();
    }

    @Test
    @DisplayName("권한을 확인한 뒤 본인이 나가면 진행 중인 조회는 나가기 전 2명 그대로, 다음 조회는 404다")
    void keepsOneSnapshotWhenMemberLeaves() throws Exception {
        long slot = slots.slot(slots.targetStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession host = newSession();
        login(host, "detail-snapshot-host");
        BrowserSession guest = newSession();
        long guestId = login(guest, "detail-snapshot-guest");
        clock.set(DAY.atTime(16, 0).atZone(SEOUL).toInstant());
        Result created = host.postWithToken(PATH, "{\"timeSlotId\":" + slot + "}", host.csrfToken());
        long gathering = rows.track(created.body().path("data").path("gatheringId").asLong());
        rows.join(gathering, guestId, slot, DAY.atTime(15, 0));

        var reached = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        // 접근 권한을 확인한 뒤, 인원을 세기 직전에 서버 스레드를 잠시 멈춘다
        doAnswer(call -> {
            reached.countDown();
            if (!resume.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("나가기 커밋 대기 시간 초과");
            }
            return call.callRealMethod();
        }).when(participations).countCurrent(anyLong());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Result> pending = pool.submit(() -> guest.get(PATH + "/" + gathering));
            try {
                assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
                // 다른 연결에서 나가기를 커밋한 뒤 조회를 계속한다
                rows.leave(gathering, guestId, "LEFT");
            } finally {
                resume.countDown();
            }
            Result response = pending.get(10, TimeUnit.SECONDS);
            assertThat(response.status()).isEqualTo(200);
            assertThat(response.body().path("data").path("visitorCount").asInt()).isEqualTo(2);
            assertThat(response.body().path("data").path("payerCount").asInt()).isEqualTo(2);
        }

        assertThat(guest.get(PATH + "/" + gathering).status()).isEqualTo(404);
        assertThat(host.get(PATH + "/" + gathering).body().path("data").path("visitorCount").asInt()).isEqualTo(1);
    }

    private long login(BrowserSession browser, String localPart) {
        String address = email(localPart);
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result signup = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(signup.status()).isEqualTo(201);
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
        return signup.body().path("data").path("memberId").asLong();
    }
}

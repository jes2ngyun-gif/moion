package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;

import com.moion.gathering.service.InviteTokenGenerator;
import com.moion.gathering.support.GatheringFixture;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 세 번째 INSERT(초대 링크)를 일부러 실패시킨다. 토큰 발급만 대역으로 바꾸고 HTTP 요청과 SQL은 실제 구현을 쓴다
@ExtendWith(OutputCaptureExtension.class)
class GatheringCreationRollbackTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PATH = "/api/gatherings";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    @MockitoSpyBean
    private InviteTokenGenerator tokens;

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
    @DisplayName("링크 저장이 토큰 중복으로 실패하면 500이고 새 모임·참여·링크가 남지 않으며 토큰이 응답과 로그에 없다")
    void rollsBackAllRowsWhenLinkInsertFails(CapturedOutput output) {
        long slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 0);
        BrowserSession alice = newSession();
        long aliceId = login(alice, email("first"));
        BrowserSession bob = newSession();
        long bobId = login(bob, email("second"));
        clock.set(DAY.atTime(16, 0).atZone(SEOUL).toInstant());

        Result first = create(alice, slot);
        assertThat(first.status()).isEqualTo(201);
        long aliceGathering = first.body().path("data").path("gatheringId").asLong();
        String usedToken = (String) gatherings.link(aliceGathering).get("token");

        // 다른 회원의 모임에 이미 쓴 토큰을 다시 발급하게 한다. invite_link_u1에서 막힌다
        doReturn(usedToken).when(tokens).generate();
        Result failed = create(bob, slot);

        // 회원 중복(409)으로 바꾸지 않고 서버 오류로 끝낸다
        assertThat(failed.status()).isEqualTo(500);
        assertThat(failed.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(failed.body().path("errors").isEmpty()).isTrue();
        assertThat(failed.body().has("details")).isFalse();
        assertThat(failed.body().toString()).doesNotContain(usedToken);
        // 앞의 두 INSERT(모임·참여)도 함께 롤백된다
        assertThat(gatherings.gatheringCount(bobId)).isZero();
        assertThat(gatherings.participantCount(bobId)).isZero();
        assertThat(gatherings.linkCount(bobId)).isZero();
        assertThat(bob.get("/api/members/me").body().path("data").path("activeGatherings").isEmpty()).isTrue();
        // 먼저 만든 모임의 링크는 그대로다
        assertThat(gatherings.link(aliceGathering)).containsEntry("token", usedToken)
                .containsEntry("status", "VALID");
        assertThat(gatherings.linkCount(aliceId)).isEqualTo(1);
        // 서버 로그에는 작업 이름과 DB 오류 번호만 남고 토큰 원문은 없다
        assertThat(output.getAll()).contains("insertFirstLink").contains("1062").doesNotContain(usedToken);

        // 실패한 회원은 다시 요청해 정상적으로 만들 수 있다
        doCallRealMethod().when(tokens).generate();
        Result retried = create(bob, slot);
        assertThat(retried.status()).isEqualTo(201);
        assertThat(gatherings.gatheringCount(bobId)).isEqualTo(1);
        assertThat(gatherings.participantCount(bobId)).isEqualTo(1);
        assertThat(gatherings.linkCount(bobId)).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(usedToken)
                .doesNotContain((String) gatherings.link(
                        retried.body().path("data").path("gatheringId").asLong()).get("token"));
    }

    private Result create(BrowserSession browser, long slot) {
        return browser.postWithToken(PATH, "{\"timeSlotId\":" + slot + "}", browser.csrfToken());
    }

    private long login(BrowserSession browser, String address) {
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result signup = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(signup.status()).isEqualTo(201);
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
        return signup.body().path("data").path("memberId").asLong();
    }
}

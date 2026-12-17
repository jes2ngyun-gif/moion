package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

import com.moion.member.repository.MyInfoQueryRepository;
import com.moion.member.support.MyInfoFixture;
import com.moion.member.support.SignupApiTestSupport;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 조회 시점만 제어한다. 직원 소속을 읽는 SQL과 HTTP 요청은 실제 구현을 사용한다.
class MyInfoSnapshotTest extends SignupApiTestSupport {

    @MockitoSpyBean
    private MyInfoQueryRepository queries;

    @Test
    @DisplayName("조회 도중 직원 권한이 회수되면 진행 중인 조회는 기존 시점, 다음 조회는 회수 후 상태를 읽는다")
    void readsOneSnapshotPerRequest() throws Exception {
        var browser = newSession();
        String address = email("my-info-snapshot");
        var signup = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(signup.status()).isEqualTo(201);
        long memberId = signup.body().path("data").path("memberId").asLong();
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);

        var rows = new MyInfoFixture(jdbcTemplate);
        var reached = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        String path = "/api/members/me";
        try (var pool = Executors.newSingleThreadExecutor()) {
            long operatorId = rows.operator();
            long storeId = rows.store();
            long grantId = rows.grant(memberId, storeId, operatorId);

            // 첫 SELECT 이후, 직원 SELECT 직전에 서버 스레드를 잠시 멈춘다.
            doAnswer(call -> {
                reached.countDown();
                if (!resume.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("권한 회수 대기 시간 초과");
                }
                return call.callRealMethod();
            }).when(queries).findStaffStores(memberId);

            var first = pool.submit(() -> browser.get(path));
            try {
                assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
                // HTTP 요청과 다른 연결에서 회수와 커밋을 끝낸 뒤 조회를 계속한다.
                rows.revoke(grantId, operatorId);
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM store_staff WHERE id = ?", String.class, grantId))
                        .isEqualTo("REVOKED");
            } finally {
                resume.countDown();
            }
            var response = first.get(10, TimeUnit.SECONDS);
            assertThat(response.status()).isEqualTo(200);
            var previous = response.body().path("data").path("staffStores");
            assertThat(previous.size()).isEqualTo(1);
            assertThat(previous.get(0).path("storeId").asLong()).isEqualTo(storeId);

            // 같은 브라우저로 다시 조회하면 새 트랜잭션에서 회수된 상태를 읽는다.
            var next = browser.get(path);
            assertThat(next.status()).isEqualTo(200);
            assertThat(next.body().path("data").path("staffStores").size()).isZero();
        } finally {
            rows.cleanUp();
        }
    }
}

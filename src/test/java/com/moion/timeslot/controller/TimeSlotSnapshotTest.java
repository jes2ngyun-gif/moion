package com.moion.timeslot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.repository.TimeSlotQueryRepository;
import com.moion.timeslot.support.TimeSlotFixture;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 다른 연결의 쓰기와 조회의 순서만 제어한다. HTTP 요청과 SQL은 실제 구현을 쓴다.
class TimeSlotSnapshotTest extends SignupApiTestSupport {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final String PATH = "/api/time-slots?date=2026-12-20";

    @MockitoSpyBean
    private TimeSlotQueryRepository slots;

    @Autowired
    private DataSource dataSource;

    @Value("${moion.store.id}")
    private long configuredStoreId;

    private TimeSlotFixture rows;
    private long slot;

    @BeforeEach
    void prepareRows() {
        rows = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        slot = rows.slot(rows.targetStore(), DAY.atTime(19, 0), 20, 14);
    }

    @AfterEach
    void removeRows() {
        rows.cleanUp();
    }

    @Test
    @DisplayName("다른 연결이 확보 좌석을 바꾸고 커밋하기 전에는 두 회원의 조회가 기다리지 않고 6석을, 커밋 뒤 새 조회는 0석을 읽는다")
    void readsCommittedValueWithoutWaiting() throws Exception {
        BrowserSession first = member("snapshot-a");
        BrowserSession second = member("snapshot-b");
        at16();

        try (Connection writer = dataSource.getConnection();
             var pool = Executors.newFixedThreadPool(2)) {
            writer.setAutoCommit(false);
            try {
                updateSecured(writer, 20);
                // 행 잠금을 쥔 쓰기가 끝나지 않았어도 조회는 잠금 없이 커밋된 값을 읽고 끝나야 한다
                Future<Integer> a = pool.submit(() -> remaining(first));
                Future<Integer> b = pool.submit(() -> remaining(second));
                assertThat(a.get(5, TimeUnit.SECONDS)).isEqualTo(6);
                assertThat(b.get(5, TimeUnit.SECONDS)).isEqualTo(6);
                writer.commit();
            } finally {
                writer.rollback();
                writer.setAutoCommit(true);
            }
        }
        assertThat(remaining(first)).isZero();
        assertThat(remaining(second)).isZero();
    }

    @Test
    @DisplayName("다른 연결이 쓰기를 롤백하면 새 조회도 6석 그대로다")
    void ignoresRolledBackWrite() throws Exception {
        BrowserSession browser = member("snapshot-rollback");
        at16();

        try (Connection writer = dataSource.getConnection();
             var pool = Executors.newSingleThreadExecutor()) {
            writer.setAutoCommit(false);
            try {
                updateSecured(writer, 20);
                assertThat(pool.submit(() -> remaining(browser)).get(5, TimeUnit.SECONDS)).isEqualTo(6);
            } finally {
                writer.rollback();
                writer.setAutoCommit(true);
            }
        }
        assertThat(remaining(browser)).isEqualTo(6);
        assertThat(rows.securedCount(slot)).isEqualTo(14);
    }

    @Test
    @DisplayName("회원 확인 직후 다른 연결이 변경을 커밋해도 진행 중인 조회는 처음 시점의 6석, 다음 조회는 0석이다")
    void keepsOneSnapshotPerRequest() throws Exception {
        BrowserSession browser = member("snapshot-pause");
        at16();
        var reached = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        // 회원 확인(첫 SELECT) 뒤, 회차 SELECT 직전에 서버 스레드를 잠시 멈춘다
        doAnswer(call -> {
            reached.countDown();
            if (!resume.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("변경 커밋 대기 시간 초과");
            }
            return call.callRealMethod();
        }).when(slots).findByStoreAndPeriod(anyLong(), any(), any());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> pending = pool.submit(() -> remaining(browser));
            try {
                assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
                jdbcTemplate.update("UPDATE time_slot SET secured_count = 20 WHERE id = ?", slot);
                assertThat(rows.securedCount(slot)).isEqualTo(20);
            } finally {
                resume.countDown();
            }
            assertThat(pending.get(10, TimeUnit.SECONDS)).isEqualTo(6);
        }
        assertThat(remaining(browser)).isZero();
    }

    private BrowserSession member(String localPart) {
        BrowserSession browser = newSession();
        String address = email(localPart);
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        assertThat(browser.signup(address, PASSWORD, browser.startVerification()).status()).isEqualTo(201);
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        return browser;
    }

    private void at16() {
        clock.set(DAY.atTime(16, 0).atZone(SEOUL).toInstant());
    }

    private int remaining(BrowserSession browser) {
        var result = browser.get(PATH);
        assertThat(result.status()).isEqualTo(200);
        return result.body().path("data").path("items").get(0).path("remainingSeats").asInt();
    }

    private void updateSecured(Connection writer, int secured) throws Exception {
        try (PreparedStatement statement = writer.prepareStatement(
                "UPDATE time_slot SET secured_count = ? WHERE id = ?")) {
            statement.setInt(1, secured);
            statement.setLong(2, slot);
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
    }
}

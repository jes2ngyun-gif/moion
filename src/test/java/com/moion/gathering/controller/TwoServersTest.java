package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.MoionApplication;
import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupTestConfiguration;
import com.zaxxer.hikari.HikariDataSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

// 포트, 연결 풀, 세션이 서로 다른 앱 두 개를 한 DB에 붙인다. 잠금과 기록이 서버 메모리가 아니라 DB에 있는지 본다
class TwoServersTest extends CartItemTestSupport {

    private static final int ROUNDS = 5;

    @Autowired
    private HikariDataSource dataSource;

    @Test
    @DisplayName("서버 두 대에 나눠 보내도 동시 수정은 한 건만, 같은 회원의 동시 확인은 한 기록만 남는다. 재시작해도 그대로다")
    void sharesLockAndRecordsThroughDatabase() throws Exception {
        User host = user("servers-host");
        User guest = user("servers-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);

        try (ConfigurableApplicationContext second = startSecondServer()) {
            assertThat(second.getBean(HikariDataSource.class)).isNotSameAs(dataSource);
            assertThat(port(second)).isNotEqualTo(port);
            BrowserSession guestOnSecond = login(second, guest);

            for (int round = 0; round < ROUNDS; round++) {
                int now = revision(gathering);
                int quantity = 10 + round * 2;
                List<Result> edits = together(() -> put(host, gathering, meat, quantity, now),
                        () -> put(guestOnSecond, gathering, meat, quantity + 1, now));
                assertThat(edits).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
                assertThat(revision(gathering)).isEqualTo(now + 1);
                int saved = edits.get(0).status() == 200 ? quantity : quantity + 1;
                assertThat(line(gathering, meat)).containsEntry("quantity", saved);

                long amount = saved * 10_000L;
                List<Result> confirms = together(() -> confirmAmount(guest, gathering, now + 1, amount, false),
                        () -> confirmAmount(guestOnSecond, gathering, now + 1, amount, false));
                assertThat(confirms).extracting(Result::status).containsExactlyInAnyOrder(200, 201);
                assertThat(confirmationId(confirms.get(0))).isEqualTo(confirmationId(confirms.get(1)));
                assertThat(confirmations(gathering)).hasSize(round + 1);
            }
        }

        // 두 번째 서버를 끄고 새로 띄운다. 세션은 사라져 다시 로그인하지만 장바구니와 확인은 남아 있다
        String before = fullState(gathering);
        var last = confirmations(gathering).get(ROUNDS - 1);
        try (ConfigurableApplicationContext restarted = startSecondServer()) {
            Result again = confirmAmount(login(restarted, guest), gathering, revision(gathering),
                    (long) last.get("amount"), false);
            assertThat(again.status()).isEqualTo(200);
            assertThat(confirmationId(again)).isEqualTo(last.get("id"));
        }
        assertThat(fullState(gathering)).isEqualTo(before);
    }

    @Test
    @DisplayName("서버 두 대에서 동시에 동반인을 등록하면 한 건만 남고, 마지막 한 자리에 초대 참여가 겹쳐도 8명을 넘지 않는다")
    void sharesCompanionLockThroughDatabase() throws Exception {
        User host = user("servers-bring-host");
        User guest = user("servers-bring-guest");
        User late = user("servers-bring-late");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());

        try (ConfigurableApplicationContext second = startSecondServer()) {
            BrowserSession guestOnSecond = login(second, guest);
            BrowserSession lateOnSecond = login(second, late);
            for (int round = 0; round < ROUNDS; round++) {
                int now = revision(gathering);
                int[] mine = round % 2 == 0 ? new int[] {1, 0} : new int[] {1};
                List<Result> results = together(() -> bring(host, gathering, now, mine),
                        () -> bring(guestOnSecond, gathering, now, mine));
                assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
                assertThat(revision(gathering)).isEqualTo(now + 1);
                User winner = results.get(0).status() == 200 ? host : guest;
                assertThat(companions(gathering, winner)).hasSize(mine.length);
                // 다음 회차에 두 사람 모두 실제로 바뀌는 요청이 되도록 비워 둔다
                bring(winner, gathering, now + 1);
            }

            for (int round = 0; round < ROUNDS; round++) {
                bring(host, gathering, revision(gathering), 1, 1, 1, 1, 1);
                int now = revision(gathering);
                List<Result> results = together(() -> bring(guest, gathering, now, 1),
                        () -> join(lateOnSecond, invite.token()));
                assertThat(results).extracting(Result::status).isIn(List.of(200, 422), List.of(409, 201));
                assertThat(finalCheckData(host, gathering).path("visitorCount").asInt()).isEqualTo(8);
                // 한 자리가 빈 상태로 되돌린다
                if (results.get(1).status() == 201) {
                    rows.leave(gathering, late.id(), "LEFT");
                } else {
                    bring(guest, gathering, now + 1);
                }
            }
        }
    }

    @Test
    @DisplayName("서버 두 대에 매장 요청을 동시에 보내도 요청은 한 건이다. 재시작한 서버도 같은 요청을 돌려준다")
    void issuesOneStoreRequestAcrossServers() throws Exception {
        List<Long> requested = new ArrayList<>();
        User lastHost = null;
        try (ConfigurableApplicationContext second = startSecondServer()) {
            for (int round = 0; round < ROUNDS; round++) {
                User host = user("servers-request-host-" + round);
                User guest = user("servers-request-guest-" + round);
                Invite invite = create(host, slot);
                long gathering = invite.gatheringId();
                join(guest, invite.token());
                put(host, gathering, meat(20_000), 2, 2);
                confirmAmount(host, gathering, 3, 20_000, false);
                confirmAmount(guest, gathering, 3, 20_000, false);
                BrowserSession hostOnSecond = login(second, host);
                // 두 번째 앱은 시계도 따로 가진다. 요청 가능한 같은 시각으로 맞춘다
                second.getBean(com.moion.member.supprot.MutableClock.class).set(clock.instant());

                List<Result> results = together(() -> requestStore(host.browser(), gathering),
                        () -> requestStore(hostOnSecond, gathering));

                assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 201);
                assertThat(results.get(0).body().path("data")).isEqualTo(results.get(1).body().path("data"));
                assertThat(count("order_sheet WHERE gathering_id = ?", gathering)).isEqualTo(1);
                assertThat(count("business_event WHERE gathering_id = ?", gathering)).isEqualTo(1);
                assertThat(count("""
                        notification WHERE source_type = 'EVENT' AND source_id IN
                            (SELECT id FROM business_event WHERE gathering_id = ?)
                        """, gathering)).isEqualTo(2);
                requested.add(gathering);
                lastHost = host;
            }
        }

        long last = requested.get(ROUNDS - 1);
        String before = fullState(last);
        try (ConfigurableApplicationContext restarted = startSecondServer()) {
            Result again = requestStore(login(restarted, lastHost), last);
            assertThat(again.status()).isEqualTo(200);
            assertThat(again.body().path("data")).isEqualTo(requestStore(lastHost.browser(), last).body().path("data"));
        }
        assertThat(fullState(last)).isEqualTo(before);
    }

    private static Result requestStore(BrowserSession browser, long gatheringId) {
        return browser.postWithToken("/api/gatherings/" + gatheringId + "/store-requests", "{\"draftRevision\":3}",
                browser.csrfToken());
    }

    private int count(String fromAndWhere, long gatheringId) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + fromAndWhere, Integer.class, gatheringId);
    }

    // 첫 번째 서버가 쓰는 DB 주소를 그대로 넘긴다. 포트 0은 비어 있는 포트를 골라 쓰라는 뜻이다
    private ConfigurableApplicationContext startSecondServer() {
        return new SpringApplicationBuilder(MoionApplication.class, SignupTestConfiguration.class)
                .run("--server.port=0",
                        "--spring.datasource.url=" + dataSource.getJdbcUrl(),
                        "--spring.datasource.username=" + dataSource.getUsername(),
                        "--spring.datasource.password=" + dataSource.getPassword(),
                        "--moion.store.id=" + configuredStoreId);
    }

    private BrowserSession login(ConfigurableApplicationContext server, User user) {
        BrowserSession browser = new BrowserSession(port(server));
        browser.fetchCsrf();
        assertThat(browser.login(user.address(), PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
        return browser;
    }

    private static int port(ConfigurableApplicationContext server) {
        return server.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    // 두 요청이 준비된 뒤 함께 보낸다. 어느 쪽이 먼저 잠글지는 정하지 않는다
    private static List<Result> together(Callable<Result> first, Callable<Result> second) throws Exception {
        var ready = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Result> a = pool.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            Future<Result> b = pool.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
    }
}

package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.ConfirmationRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.support.EditingRaceTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 매장 요청이 다른 요청과 겹칠 때. 순서만 정하고 HTTP 요청, 잠금, SQL은 실제 구현을 쓴다
class StoreRequestConcurrencyTest extends EditingRaceTestSupport {

    // 수량 변경, 메뉴 삭제, 동반인 등록. 셋 다 접수와 같은 모임 잠금을 쓴다
    private static final List<String> EDITS = List.of("put", "remove", "bring");

    @MockitoSpyBean
    private ParticipationRepository participationRepository;

    @MockitoSpyBean
    private CartRepository cartRepository;

    @MockitoSpyBean
    private ConfirmationRepository confirmationRepository;

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("예약자가 두 브라우저에서 동시에 요청하면 201과 200이고 같은 요청이다. 한 번만 저장된다")
    void issuesOnceForSimultaneousRequests() throws Exception {
        Party party = confirmedSix("race-same");
        BrowserSession second = secondBrowser(party.host());
        at(DAY.atTime(16, 0));
        meetAtGatheringLock();

        List<Result> results = together(() -> request(party.host(), party.id(), 7),
                () -> request(second, party.id(), 7));

        assertThat(statuses(results)).containsExactly(200, 201);
        assertThat(data(results.get(0))).isEqualTo(data(results.get(1)));
        assertIssuedOnce(party);
        assertThat(slots.securedCount(slot)).isEqualTo(14);
    }

    @Test
    @DisplayName("2명이 확인하지 않은 채 동시에 두 번 요청하면 둘 다 409이고 알림은 두 사람에게 한 번씩이다")
    void remindsOnceForSimultaneousRequests() throws Exception {
        Party party = party("race-missing", 4, 4);
        confirmMine(party.host(), party.id());
        confirmMine(party.guest(1), party.id());
        BrowserSession second = secondBrowser(party.host());
        at(DAY.atTime(16, 0));
        meetAtGatheringLock();

        List<Result> results = together(() -> request(party.host(), party.id(), 5),
                () -> request(second, party.id(), 5));

        results.forEach(result -> assertError(result, 409, "CONFIRMATION_INCOMPLETE"));
        assertThat(events(party.id())).hasSize(1);
        assertThat(recipients(party.id(), REMINDED))
                .containsExactlyInAnyOrderElementsOf(party.memberIds().subList(2, 4));
        assertNothingIssued(party.id());
    }

    @Test
    @DisplayName("메뉴 수량 변경, 삭제나 동반인 등록이 먼저 저장되면 기다리던 요청은 409이고 주문서가 없다")
    void rejectsRequestAfterEdit() throws Exception {
        for (String edit : EDITS) {
            Party party = pair("race-first-" + edit);
            List<Result> results = secondGoesFirst(() -> request(party.host(), party.id(), 3),
                    () -> edit(party, edit));

            assertThat(results.get(1).status()).isEqualTo(200);
            assertError(results.get(0), 409, "DRAFT_REVISION_MISMATCH");
            assertNothingIssued(party.id());
            assertThat(events(party.id())).isEmpty();
        }
    }

    @Test
    @DisplayName("매장 요청이 먼저 저장되면 기다리던 수량 변경, 삭제와 동반인 등록은 409이고 주문서가 장바구니, 인원과 같다")
    void rejectsEditAfterRequest() throws Exception {
        for (String edit : EDITS) {
            Party party = pair("race-later-" + edit);
            List<Result> results = secondGoesFirst(() -> edit(party, edit),
                    () -> request(party.host(), party.id(), 3));

            assertThat(results.get(1).status()).isEqualTo(201);
            assertError(results.get(0), 409, "GATHERING_NOT_EDITABLE");
            assertIssuedOnce(party);
            assertThat(line(party.id(), party.meat())).containsEntry("quantity", 2);
            assertThat(items(party.id()).get(0)).containsEntry("quantity", 2);
            assertThat(companions(party.id())).isEmpty();
            assertThat(sheets(party.id()).get(0)).containsEntry("visitor_count", 2);
        }
    }

    @Test
    @DisplayName("새 사람의 참여가 먼저면 옛 화면의 요청은 409, 요청이 먼저면 초대 링크가 닫혀 참여가 404다")
    void ordersRequestAndJoin() throws Exception {
        User late = user("race-join-late");
        Party joined = pair("race-join-first");
        List<Result> joinFirst = secondGoesFirst(() -> request(joined.host(), joined.id(), 3),
                () -> join(late, joined.token()));
        assertThat(joinFirst.get(1).status()).isEqualTo(201);
        assertError(joinFirst.get(0), 409, "DRAFT_REVISION_MISMATCH");
        assertNothingIssued(joined.id());

        doCallRealMethod().when(gatheringRepository).lockById(anyLong());
        User later = user("race-join-later");
        Party requested = pair("race-join-second");
        List<Result> requestFirst = secondGoesFirst(() -> join(later, requested.token()),
                () -> request(requested.host(), requested.id(), 3));
        assertThat(requestFirst.get(1).status()).isEqualTo(201);
        assertError(requestFirst.get(0), 404, "INVITE_UNAVAILABLE");
        assertIssuedOnce(requested);
    }

    @Test
    @DisplayName("마지막 확인이 먼저면 바로 접수한다. 요청이 먼저면 안내만 남고, 확인한 뒤 같은 버전으로 접수한다")
    void ordersRequestAndLastConfirmation() throws Exception {
        Party confirmedFirst = party("race-confirm-first", 2, 2);
        confirmMine(confirmedFirst.host(), confirmedFirst.id());
        List<Result> results = secondGoesFirst(() -> request(confirmedFirst.host(), confirmedFirst.id(), 3),
                () -> confirmAmount(confirmedFirst.guest(1), confirmedFirst.id(), 3, 20_000, false));
        assertThat(results).extracting(Result::status).containsExactly(201, 201);
        assertThat(recipients(confirmedFirst.id(), REMINDED)).isEmpty();

        doCallRealMethod().when(gatheringRepository).lockById(anyLong());
        Party requestedFirst = party("race-confirm-later", 2, 2);
        confirmMine(requestedFirst.host(), requestedFirst.id());
        results = secondGoesFirst(
                () -> confirmAmount(requestedFirst.guest(1), requestedFirst.id(), 3, 20_000, false),
                () -> request(requestedFirst.host(), requestedFirst.id(), 3));
        assertError(results.get(1), 409, "CONFIRMATION_INCOMPLETE");
        assertThat(results.get(0).status()).isEqualTo(201);
        assertThat(recipients(requestedFirst.id(), REMINDED)).containsExactly(requestedFirst.guest(1).id());
        assertThat(request(requestedFirst.host(), requestedFirst.id(), 3).status()).isEqualTo(201);

        // 접수한 뒤에는 이미 한 확인을 다시 보내도 편집할 수 없는 모임이다
        assertError(confirmAmount(requestedFirst.guest(1), requestedFirst.id(), 3, 20_000, false),
                409, "GATHERING_NOT_EDITABLE");
    }

    @Test
    @DisplayName("모임 잠금을 기다리는 동안 탈퇴하면 401, 나가면 404, 예약자가 아니게 되면 403이다. 이미 접수한 결과도 보여 주지 않는다")
    void checksRequesterAgainAfterLock() {
        Party party = pair("race-host");
        assertThat(request(party.host(), party.id(), 3).status()).isEqualTo(201);
        String before = requestState(party.id());

        Result withdrawn = requestAfter(party, () -> jdbcTemplate.update(
                "UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", party.host().id()));
        assertError(withdrawn, 401, "AUTH_REQUIRED");
        jdbcTemplate.update("UPDATE member SET status = 'ACTIVE' WHERE id = ?", party.host().id());

        Result changed = requestAfter(party, () -> jdbcTemplate.update(
                "UPDATE gathering SET host_member_id = ? WHERE id = ?", party.guest(1).id(), party.id()));
        assertError(changed, 403, "NOT_GATHERING_HOST");
        jdbcTemplate.update("UPDATE gathering SET host_member_id = ? WHERE id = ?", party.host().id(), party.id());
        assertThat(requestState(party.id())).isEqualTo(before);

        Result left = requestAfter(party, () -> rows.leave(party.id(), party.host().id(), "LEFT"));
        assertError(left, 404, "GATHERING_NOT_FOUND");
    }

    @Test
    @DisplayName("모임이나 메뉴의 잠금을 기다리는 동안 마감이 지나면 422이고 저장하지 않는다")
    void checksDeadlineAfterWaiting() {
        Party party = pair("race-deadline");
        at(DAY.atTime(17, 0));
        Result afterGathering = requestAfter(party, () -> at(DAY.atTime(17, 0, 1)));
        assertError(afterGathering, 422, "REQUEST_WINDOW_CLOSED");

        doCallRealMethod().when(gatheringRepository).lockById(anyLong());
        at(DAY.atTime(17, 0));
        doAnswer(call -> {
            Object menus = call.callRealMethod();
            at(DAY.atTime(17, 0, 0, 1));
            return menus;
        }).when(cartRepository).lockMenus(any());
        assertError(request(party.host(), party.id(), 3), 422, "REQUEST_WINDOW_CLOSED");
        assertNothingIssued(party.id());
        assertThat(events(party.id())).isEmpty();
    }

    @Test
    @DisplayName("접수하는 동안에는 다른 연결에서 메뉴 단가와 매장 인원 기준을 바꿀 수 없다. 끝난 뒤 바꿔도 주문서는 그대로다")
    void holdsPriceAndStoreUntilCommit() {
        Party party = pair("race-price");
        String raise = "UPDATE menu SET price = 30000 WHERE id = " + party.meat();
        String shrink = "UPDATE store SET max_party = 3 WHERE id = " + configuredStoreId;
        doAnswer(call -> {
            assertThatThrownBy(() -> onAnotherConnection(raise)).hasMessageContaining("Lock wait timeout");
            assertThatThrownBy(() -> onAnotherConnection(shrink)).hasMessageContaining("Lock wait timeout");
            return call.callRealMethod();
        }).when(confirmationRepository).findLatest(anyLong(), anyInt(), anyBoolean());

        assertThat(request(party.host(), party.id(), 3).status()).isEqualTo(201);

        onAnotherConnection(raise);
        onAnotherConnection(shrink);
        assertThat(items(party.id()).get(0)).containsEntry("unit_price", 20_000L);
        assertThat(sheets(party.id()).get(0)).containsEntry("total_amount", 40_000L);
    }

    @Test
    @DisplayName("두 예약자가 서로의 모임에도 참여 중일 때 동시에 요청해도 교착 없이 둘 다 201이다")
    void doesNotDeadlockWhenHostsJoinEachOther() throws Exception {
        long nextDay = slots.slot(configuredStoreId, DAY.plusDays(1).atTime(19, 0), 20, 0);
        User a = user("race-cross-a");
        User b = user("race-cross-b");
        Invite first = create(a, slot);
        Invite second = create(b, nextDay);
        join(b, first.token());
        join(a, second.token());
        long meat = meat(20_000);
        put(a, first.gatheringId(), meat, 2, 2);
        put(b, second.gatheringId(), meat, 2, 2);
        for (User user : List.of(a, b)) {
            confirmAmount(user, first.gatheringId(), 3, 20_000, false);
            BrowserSession browser = user.browser();
            assertThat(browser.postWithToken(confirmationPath(second.gatheringId()),
                    confirmationBody(3, nextDay, 20_000, true, false), browser.csrfToken()).status()).isEqualTo(201);
        }

        // 둘 다 본인의 회원 행을 잡은 뒤에 서로에게 알림을 쓰게 한다
        var barrier = new CyclicBarrier(2);
        doAnswer(call -> {
            Object active = call.callRealMethod();
            barrier.await(10, TimeUnit.SECONDS);
            return active;
        }).when(participationRepository).shareActiveMember(anyLong());

        List<Result> results = together(() -> request(a, first.gatheringId(), 3),
                () -> request(b, second.gatheringId(), 3));

        assertThat(statuses(results)).containsExactly(201, 201);
        for (long gathering : List.of(first.gatheringId(), second.gatheringId())) {
            assertThat(sheets(gathering)).hasSize(1);
            assertThat(inbox(gathering)).hasSize(1);
            assertThat(recipients(gathering, CREATED)).containsExactlyInAnyOrder(a.id(), b.id());
        }
    }

    // 요청을 모임 잠금 직전에 멈춰 두고 change를 끝낸 뒤 이어서 보낸다
    private Result requestAfter(Party party, Runnable change) {
        AtomicBoolean changed = new AtomicBoolean();
        doAnswer(call -> {
            if (changed.compareAndSet(false, true)) {
                change.run();
            }
            return call.callRealMethod();
        }).when(gatheringRepository).lockById(anyLong());
        return request(party.host(), party.id(), 3);
    }

    // 잠금을 1초만 기다리는 별도 연결로 바로 커밋한다. 연결의 설정은 돌려주기 전에 원래대로 바꾼다
    private void onAnotherConnection(String sql) {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            statement.execute("SET innodb_lock_wait_timeout = 1");
            try {
                statement.executeUpdate(sql);
            } finally {
                statement.execute("SET innodb_lock_wait_timeout = DEFAULT");
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private Result edit(Party party, String what) {
        User guest = party.guest(1);
        return switch (what) {
            case "put" -> put(guest, party.id(), party.meat(), 3, 3);
            case "remove" -> remove(guest, party.id(), party.meat(), 3);
            default -> bring(guest, party.id(), 3, 1);
        };
    }

    // 2명이 20,000원씩 확인한 모임. 버전은 3이다
    private Party pair(String prefix) {
        doCallRealMethod().when(gatheringRepository).lockById(anyLong());
        Party party = party(prefix, 2, 2);
        confirmAll(party);
        return party;
    }
}

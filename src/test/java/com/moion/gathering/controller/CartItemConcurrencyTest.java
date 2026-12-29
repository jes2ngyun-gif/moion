package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.anyList;

import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.support.CartItemTestSupport;
import com.moion.member.support.BrowserSession.Result;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// 요청 순서만 제어한다. HTTP 요청, 잠금, SQL은 실제 구현을 쓴다
class CartItemConcurrencyTest extends CartItemTestSupport {

    // MySQL 오류 번호: NOWAIT로 잠그려는 행을 다른 연결이 잡고 있다
    private static final int LOCKED_BY_OTHER = 3572;

    @MockitoSpyBean
    private GatheringRepository gatheringRepository;

    @MockitoSpyBean
    private CartRepository cartRepository;

    @MockitoSpyBean
    private ParticipationRepository participationRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("두 사람이 같은 화면에서 같은 메뉴를 5개와 6개로 동시에 지정하면 200과 409이고 먼저 저장한 값만 남는다")
    void savesOnlyOneForSameMenu() throws Exception {
        User host = user("cart-race-host");
        User guest = user("cart-race-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        meetAtGatheringLock();

        List<Result> results = together(
                () -> put(host, gathering, meat, 5, 2), () -> put(guest, gathering, meat, 6, 2));

        assertThat(statuses(results)).containsExactly(200, 409);
        boolean hostWon = results.get(0).status() == 200;
        assertThat(results.get(hostWon ? 1 : 0).code()).isEqualTo("DRAFT_REVISION_MISMATCH");
        assertThat(cart(gathering)).hasSize(1);
        assertThat(line(gathering, meat)).containsEntry("quantity", hostWon ? 5 : 6)
                .containsEntry("updated_by", hostWon ? host.id() : guest.id());
        assertThat(revision(gathering)).isEqualTo(3);
    }

    @Test
    @DisplayName("서로 다른 메뉴를 동시에 담아도 같은 분담안(주문 내용)이라 200과 409이고 한 줄만 남는다")
    void savesOnlyOneForDifferentMenus() throws Exception {
        User host = user("cart-menus-host");
        User guest = user("cart-menus-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        long side = rows.menu(configuredStoreId, "찌개", 10_000);
        meetAtGatheringLock();

        List<Result> results = together(
                () -> put(host, gathering, meat, 1, 2), () -> put(guest, gathering, side, 1, 2));

        assertThat(statuses(results)).containsExactly(200, 409);
        assertThat(cart(gathering)).singleElement().satisfies(saved -> assertThat(saved)
                .containsEntry("menu_id", results.get(0).status() == 200 ? meat : side));
        assertThat(revision(gathering)).isEqualTo(3);
    }

    @Test
    @DisplayName("초대 참여가 먼저 저장되면 옛 화면의 편집은 409이고, 참여가 올린 버전과 재확인 기준이 그대로 남는다")
    void rejectsEditAfterJoin() throws Exception {
        User host = user("cart-join-first-host");
        User guest = user("cart-join-first-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 1);

        List<Result> results = secondGoesFirst(
                () -> put(host, gathering, meat, 6, 2), () -> join(guest, invite.token()));

        assertError(results.get(0), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(results.get(1).status()).isEqualTo(201);
        assertThat(line(gathering, meat)).containsEntry("quantity", 5);
        assertThat(revision(gathering)).isEqualTo(3);
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(3);
        assertThat(reconfirmFrom(gathering, guest.id())).isEqualTo(3);
    }

    @Test
    @DisplayName("편집이 먼저 저장되면 초대 참여는 새 합계로 나눠, 새 합계에서 금액이 바뀌는 사람을 다시 확인하게 한다")
    void joinsWithNewTotalAfterEdit() throws Exception {
        User host = user("cart-edit-first-host");
        User second = user("cart-edit-first-2");
        User guest = user("cart-edit-first-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(second, invite.token());
        long won = rows.menu(configuredStoreId, "검산 메뉴", 1);
        put(host, gathering, won, 1, 2);
        assertThat(reconfirmFrom(gathering, second.id())).isEqualTo(2);

        List<Result> results = secondGoesFirst(
                () -> join(guest, invite.token()), () -> put(host, gathering, won, 2, 3));

        assertThat(results).extracting(Result::status).containsExactly(201, 200);
        // 편집으로 1·0원 -> 1·1원(버전 4), 참여로 1·1원 -> 2·0·0원(버전 5)
        // 옛 합계 1원으로 나눴다면 두 사람 모두 금액이 그대로라 버전 5를 받지 않는다
        assertThat(revision(gathering)).isEqualTo(5);
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(5);
        assertThat(reconfirmFrom(gathering, second.id())).isEqualTo(5);
        assertThat(reconfirmFrom(gathering, guest.id())).isEqualTo(5);
    }

    @Test
    @DisplayName("모임 잠금을 기다리는 사이 나가거나 모임이 끝나면 404, 메뉴가 확정되면 409, 탈퇴하면 401이고 담기지 않는다")
    void rechecksAfterWaiting() throws Exception {
        User host = user("cart-wait-host");
        User guest = user("cart-wait-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);

        assertError(putWhileLocked(guest, gathering, meat, () -> rows.leave(gathering, guest.id(), "LEFT")),
                404, "GATHERING_NOT_FOUND");
        rows.rejoin(gathering, guest.id(), DAY.atTime(16, 10));

        assertError(putWhileLocked(guest, gathering, meat, () -> jdbcTemplate.update(
                        "UPDATE gathering SET status = 'EDIT_LOCKED' WHERE id = ?", gathering)),
                409, "GATHERING_NOT_EDITABLE");
        jdbcTemplate.update("UPDATE gathering SET status = 'EDITING' WHERE id = ?", gathering);

        assertError(putWhileLocked(guest, gathering, meat, () -> jdbcTemplate.update(
                "UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", guest.id())), 401, "AUTH_REQUIRED");
        jdbcTemplate.update("UPDATE member SET status = 'ACTIVE' WHERE id = ?", guest.id());

        assertError(putWhileLocked(guest, gathering, meat, () -> jdbcTemplate.update(
                        "UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering)),
                404, "GATHERING_NOT_FOUND");

        assertThat(cart(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(2);
    }

    @Test
    @DisplayName("금액을 계산하는 동안 다른 연결은 그 메뉴의 가격을 바꿀 수 없고, 저장이 끝나면 바꿀 수 있다")
    void keepsPriceWhileCalculating() {
        User host = user("cart-price-host");
        long gathering = create(host, slot).gatheringId();
        long meat = meat(20_000);
        var blocked = new AtomicBoolean();
        doAnswer(call -> {
            Object menus = call.callRealMethod();
            // 새 스레드라야 이 요청의 트랜잭션이 아닌 다른 연결을 쓴다
            try (var pool = Executors.newSingleThreadExecutor()) {
                pool.submit(() -> {
                    assertThatThrownBy(() -> lockMenuNow(meat)).rootCause()
                            .isInstanceOfSatisfying(SQLException.class,
                                    e -> assertThat(e.getErrorCode()).isEqualTo(LOCKED_BY_OTHER));
                    blocked.set(true);
                }).get(10, TimeUnit.SECONDS);
            }
            return menus;
        }).when(cartRepository).lockMenus(anyCollection());

        assertThat(put(host, gathering, meat, 6, 1).status()).isEqualTo(200);

        assertThat(blocked).isTrue();
        lockMenuNow(meat);
    }

    @Test
    @DisplayName("마지막에 버전을 올리다 실패하면 새로 담은 줄은 사라지고 바꾼 줄과 재확인 기준은 원래대로다. 다시 보내면 저장된다")
    void rollsBackEverythingWhenRevisionUpdateFails() {
        User host = user("cart-fail-host");
        User guest = user("cart-fail-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        long side = rows.menu(configuredStoreId, "찌개", 10_000);
        put(host, gathering, meat, 5, 2);
        at(DAY.atTime(16, 30));
        String before = fullState(gathering);

        doThrow(new IllegalStateException("버전 저장 실패")).when(gatheringRepository)
                .updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertError(put(guest, gathering, meat, 6, 3), 500, "INTERNAL_ERROR");
        assertThat(fullState(gathering)).isEqualTo(before);
        assertError(put(guest, gathering, side, 1, 3), 500, "INTERNAL_ERROR");
        assertThat(fullState(gathering)).isEqualTo(before);

        // 장애가 풀리면 같은 요청으로 저장된다
        doCallRealMethod().when(gatheringRepository).updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertThat(put(guest, gathering, meat, 6, 3).status()).isEqualTo(200);
        assertThat(line(gathering, meat)).containsEntry("quantity", 6).containsEntry("updated_by", guest.id());
        assertThat(revision(gathering)).isEqualTo(4);
    }

    @Test
    @DisplayName("두 사람이 같은 메뉴를 동시에 빼면 200과 409이고 버전은 한 번만 오른다")
    void removesOnlyOnce() throws Exception {
        User host = user("cart-remove-host");
        User guest = user("cart-remove-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 2);
        meetAtGatheringLock();

        List<Result> results = together(
                () -> remove(host, gathering, meat, 3), () -> remove(guest, gathering, meat, 3));

        assertThat(statuses(results)).containsExactly(200, 409);
        assertThat(cart(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(4);
    }

    @Test
    @DisplayName("같은 메뉴의 수량 변경과 빼기가 동시에 오면 200과 409이고, 먼저 저장한 쪽의 결과만 남는다")
    void savesOnlyOneOfChangeAndRemoval() throws Exception {
        User host = user("cart-mixed-host");
        User guest = user("cart-mixed-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 2);
        meetAtGatheringLock();

        List<Result> results = together(
                () -> put(host, gathering, meat, 6, 3), () -> remove(guest, gathering, meat, 3));

        assertThat(statuses(results)).containsExactly(200, 409);
        if (results.get(0).status() == 200) {
            assertThat(line(gathering, meat)).containsEntry("quantity", 6);
        } else {
            assertThat(cart(gathering)).isEmpty();
        }
        assertThat(revision(gathering)).isEqualTo(4);
    }

    @Test
    @DisplayName("빼기가 먼저 저장되면 옛 화면의 수량 변경은 409이고, 뺀 메뉴가 다시 살아나지 않는다")
    void keepsRemovedMenuAfterStaleChange() throws Exception {
        User host = user("cart-stale-host");
        User guest = user("cart-stale-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 2);

        List<Result> results = secondGoesFirst(
                () -> put(host, gathering, meat, 6, 3), () -> remove(guest, gathering, meat, 3));

        assertError(results.get(0), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(results.get(1).status()).isEqualTo(200);
        assertThat(cart(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(4);
    }

    @Test
    @DisplayName("메뉴를 지운 뒤 재확인 기준이나 버전 저장이 실패하면 지운 줄이 번호·수량·수정자·시각까지 돌아온다. 다시 보내면 빠진다")
    void restoresRemovedLineWhenLaterSaveFails() {
        User host = user("cart-restore-host");
        User guest = user("cart-restore-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long meat = meat(20_000);
        put(host, gathering, meat, 5, 2);
        at(DAY.atTime(16, 30));
        String before = fullState(gathering);

        doThrow(new IllegalStateException("재확인 기준 저장 실패")).when(participationRepository)
                .requireReconfirm(anyLong(), anyList(), anyInt());
        assertError(remove(guest, gathering, meat, 3), 500, "INTERNAL_ERROR");
        assertThat(fullState(gathering)).isEqualTo(before);
        doCallRealMethod().when(participationRepository).requireReconfirm(anyLong(), anyList(), anyInt());

        doThrow(new IllegalStateException("버전 저장 실패")).when(gatheringRepository)
                .updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertError(remove(guest, gathering, meat, 3), 500, "INTERNAL_ERROR");
        assertThat(fullState(gathering)).isEqualTo(before);
        doCallRealMethod().when(gatheringRepository).updateDraftRevision(anyLong(), anyInt(), anyInt());

        assertThat(remove(guest, gathering, meat, 3).status()).isEqualTo(200);
        assertThat(cart(gathering)).isEmpty();
        assertThat(revision(gathering)).isEqualTo(4);
    }

    // 두 요청이 모두 모임 잠금 직전에 도착한 뒤 함께 출발한다
    private void meetAtGatheringLock() {
        var barrier = new CyclicBarrier(2);
        doAnswer(call -> {
            barrier.await(10, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(gatheringRepository).lockById(anyLong());
    }

    // first가 모임 잠금 직전까지 온 것을 확인하고 멈춰 둔 채 second를 끝까지 처리한 다음 first를 보낸다
    // first는 아직 잠금을 얻지 않아 second를 막지 않는다
    private List<Result> secondGoesFirst(Callable<Result> first, Callable<Result> second) throws Exception {
        var arrived = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        doAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                arrived.countDown();
                await(release);
            }
            return call.callRealMethod();
        }).when(gatheringRepository).lockById(anyLong());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Result> waiting = pool.submit(first);
            Result finished;
            try {
                await(arrived);
                finished = second.call();
            } finally {
                release.countDown();
            }
            return List.of(waiting.get(20, TimeUnit.SECONDS), finished);
        }
    }

    // 다른 연결이 모임 행을 잠근 채로 수량 지정을 보내고, 요청이 잠금에 도착하면 change를 실행한 뒤 커밋한다
    private Result putWhileLocked(User user, long gatheringId, long menuId, Runnable change) throws Exception {
        var reached = new CountDownLatch(1);
        doAnswer(call -> {
            reached.countDown();
            return call.callRealMethod();
        }).when(gatheringRepository).lockById(anyLong());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Result> pending = new TransactionTemplate(transactionManager).execute(status -> {
                jdbcTemplate.queryForList("SELECT id FROM gathering WHERE id = ? FOR UPDATE", gatheringId);
                Future<Result> request = pool.submit(() -> put(user, gatheringId, menuId, 6, 2));
                await(reached);
                change.run();
                return request;
            });
            return pending.get(20, TimeUnit.SECONDS);
        }
    }

    // 가격을 바꾸려면 얻어야 하는 잠금. 다른 연결이 잡고 있으면 기다리지 않고 바로 실패한다
    private void lockMenuNow(long menuId) {
        jdbcTemplate.queryForList("SELECT id FROM menu WHERE id = ? FOR UPDATE NOWAIT", menuId);
    }

    private static List<Result> together(Callable<Result> first, Callable<Result> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Result> a = pool.submit(first);
            Future<Result> b = pool.submit(second);
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static List<Integer> statuses(List<Result> results) {
        return results.stream().map(Result::status).sorted().toList();
    }
}

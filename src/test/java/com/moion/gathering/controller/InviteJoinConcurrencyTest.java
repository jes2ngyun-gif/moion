package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.support.InviteJoinTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// 요청 순서만 제어한다. HTTP 요청, 잠금, SQL은 실제 구현을 쓴다
class InviteJoinConcurrencyTest extends InviteJoinTestSupport {

    @MockitoSpyBean
    private GatheringRepository gatheringRepository;

    @MockitoSpyBean
    private ParticipationRepository participationRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("같은 회원이 두 브라우저에서 같은 링크를 동시에 누르면 201과 200이고 한 번만 참여한다")
    void joinsOnceForSameMember() throws Exception {
        User host = user("race-same-host");
        User guest = user("race-same-guest");
        BrowserSession second = secondBrowser(guest);
        Invite invite = create(host, slot);
        meetAtGatheringLock();

        List<Result> results = together(() -> join(guest, invite.token()), () -> join(second, invite.token()));

        assertThat(statuses(results)).containsExactly(200, 201);
        assertThat(results.get(0).body().path("data")).isEqualTo(results.get(1).body().path("data"));
        assertThat(gatherings.participantCount(guest.id())).isEqualTo(1);
        assertThat(revision(invite.gatheringId())).isEqualTo(2);
    }

    @Test
    @DisplayName("마지막 한 자리에 두 사람이 동시에 들어오면 201 한 건과 422 한 건이고 최대 인원을 넘지 않는다")
    void letsOnlyOneTakeLastPlace() throws Exception {
        User host = user("race-last-host");
        User first = user("race-last-1");
        User second = user("race-last-2");
        Invite invite = create(host, slot);
        long hostRow = (long) participation(invite.gatheringId(), host.id()).get("id");
        for (int i = 0; i < 6; i++) {
            rows.companion(hostRow, 0);
        }
        meetAtGatheringLock();

        List<Result> results = together(() -> join(first, invite.token()), () -> join(second, invite.token()));

        assertThat(statuses(results)).containsExactly(201, 422);
        assertThat(failed(results, 422).code()).isEqualTo("PARTY_SIZE_OUT_OF_RANGE");
        assertThat(gatherings.participantCount(first.id()) + gatherings.participantCount(second.id())).isEqualTo(1);
        assertThat(revision(invite.gatheringId())).isEqualTo(2);
        assertThat(slots.securedCount(slot)).isEqualTo(14);
    }

    @Test
    @DisplayName("같은 회원이 같은 회차의 두 모임에 동시에 참여하면 하나만 성공하고 409가 성공한 모임을 알려 준다")
    void joinsOnlyOneGatheringInSlot() throws Exception {
        User hostA = user("race-two-a");
        User hostB = user("race-two-b");
        User guest = user("race-two-guest");
        BrowserSession second = secondBrowser(guest);
        Invite inviteA = create(hostA, slot);
        Invite inviteB = create(hostB, slot);
        meetAtMemberLock();

        List<Result> results = together(() -> join(guest, inviteA.token()), () -> join(second, inviteB.token()));

        assertThat(statuses(results)).containsExactly(201, 409);
        assertConflictPointsToWinner(results);
        assertThat(gatherings.participantCount(guest.id())).isEqualTo(1);
        assertThat(revision(inviteA.gatheringId()) + revision(inviteB.gatheringId())).isEqualTo(3);
    }

    @Test
    @DisplayName("같은 회원의 모임 생성과 다른 모임 참여가 겹치면 하나만 성공하고 실패한 쪽의 모임이나 링크가 남지 않는다")
    void separatesCreateAndJoin() throws Exception {
        User host = user("race-create-host");
        User guest = user("race-create-guest");
        BrowserSession second = secondBrowser(guest);
        Invite invite = create(host, slot);
        meetAtMemberLock();

        List<Result> results = together(
                () -> join(guest, invite.token()),
                () -> second.postWithToken("/api/gatherings", "{\"timeSlotId\":" + slot + "}", second.csrfToken()));

        assertThat(statuses(results)).containsExactly(201, 409);
        assertConflictPointsToWinner(results);
        assertThat(gatherings.participantCount(guest.id())).isEqualTo(1);
        int created = results.get(1).status() == 201 ? 1 : 0;
        assertThat(gatherings.gatheringCount(guest.id())).isEqualTo(created);
        assertThat(gatherings.linkCount(guest.id())).isEqualTo(created);
    }

    @Test
    @DisplayName("모임 잠금을 기다리는 사이 링크 폐기·차단·마감이 먼저 커밋되면 들어올 때는 유효했어도 거부한다")
    void rechecksAfterWaiting() throws Exception {
        User host = user("race-wait-host");
        User guest = user("race-wait-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();

        Result revoked = joinWhileLocked(guest, invite, () -> rows.closeLink(gathering, "REVOKED"));
        assertError(revoked, 404, "INVITE_UNAVAILABLE");
        jdbcTemplate.update("UPDATE invite_link SET status = 'VALID', ended_at = NULL WHERE gathering_id = ?",
                gathering);

        Result blocked = joinWhileLocked(guest, invite, () -> rows.block(gathering, guest.id(), host.id()));
        assertError(blocked, 403, "PARTICIPATION_BLOCKED");
        jdbcTemplate.update("DELETE FROM gathering_block WHERE gathering_id = ?", gathering);

        at(DAY.atTime(17, 0));
        Result late = joinWhileLocked(guest, invite, () -> at(DAY.atTime(17, 0).plusNanos(1_000)));
        assertError(late, 422, "REQUEST_WINDOW_CLOSED");

        assertThat(gatherings.participantCount(guest.id())).isZero();
        assertThat(revision(gathering)).isEqualTo(1);
    }

    @Test
    @DisplayName("마지막에 분담안(주문 내용) 버전을 올리다 실패하면 재참여, 동반인 정리, 다른 사람의 재확인 기준까지 모두 되돌아간다")
    void rollsBackEverythingWhenRevisionUpdateFails() {
        User host = user("race-fail-host");
        User guest = user("race-fail-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long guestRow = (long) participation(gathering, guest.id()).get("id");
        rows.companion(guestRow, 1);
        rows.leave(gathering, guest.id(), "LEFT");
        rows.cart(gathering, rows.menu(configuredStoreId, "고기 1인분", 20_000), 6, host.id());
        String before = state(gathering);

        doThrow(new IllegalStateException("버전 저장 실패")).when(gatheringRepository)
                .updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertError(join(guest, invite.token()), 500, "INTERNAL_ERROR");
        assertThat(state(gathering)).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM companion WHERE participant_id = ?",
                Integer.class, guestRow)).isEqualTo(1);

        // 장애가 풀리면 같은 요청으로 참여할 수 있다
        doCallRealMethod().when(gatheringRepository).updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        assertThat(reconfirmFrom(gathering, host.id())).isEqualTo(3);
    }

    // 두 요청이 모두 모임 잠금 직전에 도착한 뒤 함께 출발한다
    private void meetAtGatheringLock() {
        var barrier = new CyclicBarrier(2);
        doAnswer(call -> meet(barrier, call)).when(gatheringRepository).lockById(anyLong());
    }

    // 두 요청이 모두 회원 잠금 직전에 도착한 뒤 함께 출발한다. 생성과 참여가 함께 지나는 곳이다
    private void meetAtMemberLock() {
        var barrier = new CyclicBarrier(2);
        doAnswer(call -> meet(barrier, call)).when(participationRepository).lockActiveMember(anyLong());
    }

    private static Object meet(CyclicBarrier barrier, InvocationOnMock call) throws Throwable {
        barrier.await(10, TimeUnit.SECONDS);
        return call.callRealMethod();
    }

    private static List<Result> together(Callable<Result> first, Callable<Result> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Result> a = pool.submit(first);
            Future<Result> b = pool.submit(second);
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
    }

    // 다른 연결이 모임 행을 잠근 채로 참여 요청을 보내고, 요청이 잠금에 도착하면 change를 실행한 뒤 커밋한다
    private Result joinWhileLocked(User user, Invite invite, Runnable change) throws Exception {
        var reached = new CountDownLatch(1);
        doAnswer(call -> {
            reached.countDown();
            return call.callRealMethod();
        }).when(gatheringRepository).lockById(anyLong());

        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<Result> pending = new TransactionTemplate(transactionManager).execute(status -> {
                jdbcTemplate.queryForList("SELECT id FROM gathering WHERE id = ? FOR UPDATE", invite.gatheringId());
                Future<Result> request = pool.submit(() -> join(user, invite.token()));
                await(reached);
                change.run();
                return request;
            });
            return pending.get(20, TimeUnit.SECONDS);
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

    private static Result failed(List<Result> results, int status) {
        return results.stream().filter(result -> result.status() == status).findFirst().orElseThrow();
    }

    private static void assertConflictPointsToWinner(List<Result> results) {
        Result conflict = failed(results, 409);
        assertThat(conflict.code()).isEqualTo("DUPLICATE_SLOT_PARTICIPATION");
        assertThat(conflict.body().path("details").path("conflictingGatheringId").asLong())
                .isEqualTo(failed(results, 201).body().path("data").path("gatheringId").asLong());
    }
}

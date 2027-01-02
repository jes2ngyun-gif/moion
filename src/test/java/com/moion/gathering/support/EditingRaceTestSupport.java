package com.moion.gathering.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import com.moion.gathering.repository.GatheringRepository;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 같은 모임에 요청이 겹칠 때의 순서를 정한다. 순서만 제어하고 HTTP 요청, 잠금, SQL은 실제 구현을 쓴다
public abstract class EditingRaceTestSupport extends StoreRequestTestSupport {

    @MockitoSpyBean
    protected GatheringRepository gatheringRepository;

    // 두 요청이 모두 모임 잠금 직전에 도착한 뒤 함께 출발한다
    protected void meetAtGatheringLock() {
        var barrier = new CyclicBarrier(2);
        doAnswer(call -> {
            barrier.await(10, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(gatheringRepository).lockById(anyLong());
    }

    // first가 모임 잠금 직전까지 온 것을 확인하고 멈춰 둔 채 second를 끝까지 처리한 다음 first를 보낸다
    // first는 아직 잠금을 얻지 않아 second를 막지 않는다
    protected List<Result> secondGoesFirst(Callable<Result> first, Callable<Result> second) throws Exception {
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

    protected static List<Result> together(Callable<Result> first, Callable<Result> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Result> a = pool.submit(first);
            Future<Result> b = pool.submit(second);
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        }
    }

    protected static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected static List<Integer> statuses(List<Result> results) {
        return results.stream().map(Result::status).sorted().toList();
    }
}

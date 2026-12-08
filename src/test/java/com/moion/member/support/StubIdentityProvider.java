package com.moion.member.support;

import com.moion.member.domain.AuthRoute;
import com.moion.member.service.IdentityAttempt;
import com.moion.member.service.IdentityVerificationProvider;
import com.moion.member.service.VerifiedIdentity;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// 가입 API 테스트용 인증 조회기. 돌려줄 신원, 실패, 조회 도중 멈춤을 테스트가 정한다
public class StubIdentityProvider implements IdentityVerificationProvider {

    private volatile VerifiedIdentity identity;
    private volatile RuntimeException failure;
    private volatile CountDownLatch entered;
    private volatile CountDownLatch release;
    private final AtomicInteger fetchCount = new AtomicInteger();

    public void reset() {
        identity = identity("DI-DEFAULT", "기본회원");
        failure = null;
        entered = null;
        release = null;
        fetchCount.set(0);
    }

    public void willReturn(VerifiedIdentity identity) {
        this.identity = identity;
    }

    public void willFail(RuntimeException failure) {
        this.failure = failure;
    }

    // 조회에 들어온 요청이 entered를 하나 내리고 release가 열릴 때까지 기다린다
    public void pauseFetch(CountDownLatch entered, CountDownLatch release) {
        this.entered = entered;
        this.release = release;
    }

    public int fetchCount() {
        return fetchCount.get();
    }

    public static VerifiedIdentity identity(String di, String name) {
        return new VerifiedIdentity(di, name, LocalDate.of(1993, 5, 17));
    }

    @Override
    public AuthRoute route() {
        return AuthRoute.MOCK;
    }

    @Override
    public String storeId() {
        return null;
    }

    @Override
    public String channelKey() {
        return null;
    }

    @Override
    public VerifiedIdentity fetch(IdentityAttempt attempt) {
        fetchCount.incrementAndGet();
        CountDownLatch enteredLatch = entered;
        CountDownLatch releaseLatch = release;
        if (enteredLatch != null && releaseLatch != null) {
            enteredLatch.countDown();
            try {
                if (!releaseLatch.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("테스트 조회 대기 시간 초과");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        if (failure != null) {
            throw failure;
        }
        return identity;
    }
}
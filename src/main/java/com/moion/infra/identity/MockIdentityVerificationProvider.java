package com.moion.infra.identity;

import com.moion.member.domain.AuthRoute;
import com.moion.member.service.IdentityAttempt;
import com.moion.member.service.IdentityVerificationProvider;
import com.moion.member.service.VerifiedIdentity;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

// 테스트·시연 전용 모의 어댑터. 시연 신원 A~E를 순환 배정한다.
public class MockIdentityVerificationProvider implements IdentityVerificationProvider {

    private static final List<VerifiedIdentity> DEMO_IDENTITIES = List.of(
            new VerifiedIdentity("MOION-DEMO-DI-A", "시연회원A", LocalDate.of(1990, 1, 1)),
            new VerifiedIdentity("MOION-DEMO-DI-B", "시연회원B", LocalDate.of(1991, 2, 2)),
            new VerifiedIdentity("MOION-DEMO-DI-C", "시연회원C", LocalDate.of(1992, 3, 3)),
            new VerifiedIdentity("MOION-DEMO-DI-D", "시연회원D", LocalDate.of(1993, 4, 4)),
            new VerifiedIdentity("MOION-DEMO-DI-E", "시연회원E", LocalDate.of(1994, 5, 5)));

    private final AtomicInteger nextNo = new AtomicInteger();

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
    public Integer assignDemoIdentityNo() {
        return nextNo.getAndIncrement() % DEMO_IDENTITIES.size();
    }

    @Override
    public VerifiedIdentity fetch(IdentityAttempt attempt) {
        return DEMO_IDENTITIES.get(attempt.demoIdentityNo());
    }
}
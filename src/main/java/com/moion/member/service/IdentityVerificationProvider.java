package com.moion.member.service;

import com.moion.member.domain.AuthRoute;

// 인증 결과를 가져오는 연결부. 환경 설정에 따라 구현체 하나만 등록된다
public interface IdentityVerificationProvider {

    AuthRoute route();

    // 본인인증창에 넘길 공개 값. MOCK이면 null
    String storeId();

    String channelKey();

    // Mock만 시연 신원 번호를 배정
    default Integer assignDemoIdentityNo() {
        return null;
    }

    // 인증 결과를 확인한다
    // 미완료·건 없음·필수값 누락이면 409 IDENTITY_VERIFICATION_INVALID, 조회 불가면 503 IDENTITY_PROVIDER_UNAVAILABLE
    VerifiedIdentity fetch(IdentityAttempt attempt);
}

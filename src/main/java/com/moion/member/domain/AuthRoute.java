package com.moion.member.domain;

// 본인인증 경로. 회원 행에 실제로 사용한 경로를 기록한다
public enum AuthRoute {
    MOCK,                   // 테스트·시연 환경에서 명시적으로 선택한 모의 인증
    TEST_CHANNEL            // PortOne KCP 본인인증 테스트 채널
}

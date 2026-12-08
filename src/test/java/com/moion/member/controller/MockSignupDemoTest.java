package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.TestcontainersConfiguration;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

// 실제 MOCK 어댑터로 시연 회원 5명을 가입 API로 만든다(시연 1단계와 같은 흐름)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)   // 진짜 내장 서버를 빈 포트로 띄운다
@Import(TestcontainersConfiguration.class)                                     // MySQL 컨테이너만 가져온다. SignupTestConfiguration(가짜 업체)은 가져오지 않는다
class MockSignupDemoTest {

    @LocalServerPort
    private int port;                                                           // 띄워진 서버의 포트 번호

    @Autowired
    private JdbcTemplate jdbcTemplate;                                          // DB를 직접 읽고 지우는 도구

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM member WHERE email LIKE '%@demo.test'");   // 이 테스트가 만든 시연 회원만 지운다 (다른 테스트에 영향 없게)
    }

    @Test
    @DisplayName("새 세션 5개가 시연 신원 A~E를 하나씩 받아 MOCK 회원 5명이 되고, 여섯 번째 세션은 A를 다시 받아 409")
    void createsFiveDemoMembers() {
        for (int i = 1; i <= 5; i++) {                                          // 브라우저 5개를 차례로
            BrowserSession browser = new BrowserSession(port);                  // 새 브라우저 (newSession()은 SignupApiTestSupport 것이라 여기선 직접 만든다)
            browser.fetchCsrf();                                                // CSRF 토큰 받기
            Result result = browser.signup("demo" + i + "@demo.test", "moion-password-1", browser.startVerification());   // 본인인증 시작(이때 시연 신원 배정) → 가입
            assertThat(result.status()).isEqualTo(201);                         // 5명 모두 가입되는가?
        }

        List<String> routes = jdbcTemplate.queryForList(
                "SELECT auth_route FROM member WHERE email LIKE '%@demo.test'", String.class);   // 5명의 인증 경로를 읽는다
        Integer distinctDi = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT di_hash) FROM member WHERE email LIKE '%@demo.test'", Integer.class);   // 서로 다른 DI가 몇 개인지 센다
        assertThat(routes).hasSize(5).containsOnly("MOCK");                     // 5명 모두 MOCK 경로인가?
        assertThat(distinctDi).isEqualTo(5);                                    // 5명이 모두 다른 사람(A~E)인가?

        BrowserSession sixth = new BrowserSession(port);                        // 여섯 번째 브라우저
        sixth.fetchCsrf();
        Result again = sixth.signup("demo6@demo.test", "moion-password-1", sixth.startVerification());   // 배정이 한 바퀴 돌아 다시 A를 받는다
        assertThat(again.status()).isEqualTo(409);                              // A는 이미 가입했으니 409인가?
        assertThat(again.code()).isEqualTo("MEMBER_ALREADY_EXISTS");            // "이미 가입한 사람"으로 막혔는가?
    }

    // 다른 테스트들은 SignupApiTestSupport를 상속해서 가짜 업체(StubIdentityProvider)로 바꿔 끼운 서버를 쓴다. 이 테스트는 시연 할 때 실제로 돌아갈 진짜 MOCK 어댑터 (MockIdentityVerificationProvider)가 시연 문서(docs/signup-demo.md)대로 동작하는지 봐야 해서 상속하지 않는다
}
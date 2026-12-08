package com.moion.member.support;

import com.moion.TestcontainersConfiguration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

// 가입 API 테스트 공통: 실제 내장 서버 + MySQL, 응답 뒤 DB를 다시 읽어 확인한다
// 테스트가 만든 회원(@signup.test 이메일)만 지운다. 기존 fixture 데이터는 건드리지 않는다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, SignupTestConfiguration.class})
public abstract class SignupApiTestSupport {

    protected static final String PASSWORD = "moion-password-1";
    protected static final Instant START = Instant.parse("2026-11-28T00:00:00Z");

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected StubIdentityProvider stub;

    @Autowired
    protected com.moion.member.supprot.MutableClock clock;

    @BeforeEach
    void resetState() {
        deleteTestMembers();
        stub.reset();
        clock.set(START);
    }

    @AfterEach
    void cleanUp() {
        deleteTestMembers();
    }

    // CSRF 토큰까지 받은 새 브라우저 세션
    protected BrowserSession newSession() {
        BrowserSession session = new BrowserSession(port);
        session.fetchCsrf();
        return session;
    }

    protected static String email(String localPart) {
        return localPart + "@signup.test";
    }

    protected int testMemberCount() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member WHERE email LIKE '%@signup.test'", Integer.class);
        return count == null ? 0 : count;
    }

    private void deleteTestMembers() {
        jdbcTemplate.update("DELETE FROM member WHERE email LIKE '%@signup.test'");
    }
}
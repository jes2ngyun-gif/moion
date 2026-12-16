package com.moion.global.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.TestcontainersConfiguration;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

// demo 프로필: /demo/** 는 GET만 열리고, 그 밖의 경로는 기본 보안 규칙 그대로다
// 접근 확인에는 테스트 클래스패스의 demo-static/access-check.txt를 쓴다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles({"test", "demo"})
class DemoPageAccessTest {

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("demo 프로필에서 /demo/** 의 파일은 로그인 없이 GET 200이고, 없는 파일은 404")
    void servesDemoFiles() {
        BrowserSession browser = new BrowserSession(port);

        assertThat(browser.get("/demo/access-check.txt").status()).isEqualTo(200);
        assertThat(browser.get("/demo/no-such-file.html").status()).isEqualTo(404);
    }

    @Test
    @DisplayName("demo 프로필에서도 /demo/** 에 GET이 아닌 요청은 유효한 CSRF 토큰이 있어도 403")
    void rejectsNonGetOnDemoPath() {
        BrowserSession browser = new BrowserSession(port);
        browser.fetchCsrf();

        Result result = browser.postWithToken("/demo/access-check.txt", null, browser.csrfToken());

        assertThat(result.status()).isEqualTo(403);
    }

    @Test
    @DisplayName("demo 프로필에서도 /demo/** 밖의 경로는 기존 규칙 그대로다: 인증 필요 API 401, 토큰 없는 POST 403 CSRF_INVALID")
    void keepsExistingRulesOutsideDemoPath() {
        BrowserSession browser = new BrowserSession(port);
        browser.fetchCsrf();

        // 로그인이 필요한 API를 로그인 없이 부르면 401 AUTH_REQUIRED JSON이다(로그인 구현 전에는 본문 없는 403이었다)
        // 이 경로의 컨트롤러는 아직 없다. 보안 필터가 컨트롤러보다 먼저 막는지만 본다
        Result protectedApi = browser.get("/api/members/me");
        assertThat(protectedApi.status()).isEqualTo(401);
        assertThat(protectedApi.code()).isEqualTo("AUTH_REQUIRED");
        // API가 아닌 경로는 그대로 403
        assertThat(browser.get("/access-check.txt").status()).isEqualTo(403);

        Result withoutToken = browser.postWithToken("/api/members", "{}", null);
        assertThat(withoutToken.status()).isEqualTo(403);
        assertThat(withoutToken.code()).isEqualTo("CSRF_INVALID");
    }
}

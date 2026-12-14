package com.moion.global.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.TestcontainersConfiguration;
import com.moion.member.support.BrowserSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

// demo 프로필에서 가입 시연 화면 파일 세 개가 내려오는지 확인한다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles({"test", "demo"})
class DemoSignupPageTest {

    @LocalServerPort
    private int port;

    @Test
    @DisplayName("demo 프로필에서 GET /demo/signup.html, /demo/signup.js, /demo/demo.css는 200")
    void servesSignupDemoPage() {
        BrowserSession browser = new BrowserSession(port);

        assertThat(browser.get("/demo/signup.html").status()).isEqualTo(200);
        assertThat(browser.get("/demo/signup.js").status()).isEqualTo(200);
        assertThat(browser.get("/demo/demo.css").status()).isEqualTo(200);
    }
}

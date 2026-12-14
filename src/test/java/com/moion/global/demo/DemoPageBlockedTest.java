package com.moion.global.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.TestcontainersConfiguration;
import com.moion.member.support.BrowserSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

// demo 프로필이 아니면(test만) 시연 화면 설정이 등록되지 않고 /demo/** 는 기본 보안 규칙에 막힌다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class DemoPageBlockedTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("demo 프로필이 아니면 GET /demo/signup.html은 403이고, 클래스패스에 파일이 있어도 내려주지 않는다")
    void blocksDemoPathWithoutDemoProfile() {
        BrowserSession browser = new BrowserSession(port);

        assertThat(browser.get("/demo/signup.html").status()).isEqualTo(403);
        assertThat(browser.get("/demo/signup.js").status()).isEqualTo(403);
        assertThat(browser.get("/demo/demo.css").status()).isEqualTo(403);
        assertThat(browser.get("/demo/access-check.txt").status()).isEqualTo(403);
    }

    @Test
    @DisplayName("demo 프로필이 아니면 시연 화면 설정 빈이 없다")
    void registersNoDemoBeans() {
        assertThat(context.getBeansOfType(DemoStaticResourceConfig.class)).isEmpty();
        assertThat(context.getBeansOfType(DemoSecurityConfig.class)).isEmpty();
    }
}

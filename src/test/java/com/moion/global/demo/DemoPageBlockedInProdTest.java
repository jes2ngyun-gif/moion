package com.moion.global.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.TestcontainersConfiguration;
import com.moion.member.support.BrowserSession;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

// demo와 prod가 함께 켜진 서버에서는 시연 화면 설정이 등록되지 않고 /demo/** 가 기본 보안 규칙에 막힌다
// prod + MOCK은 기동 자체가 실패하므로, 기동 가능한 TEST_CHANNEL 설정(가짜 값)으로 띄운다
// base-url은 루프백으로 두어 혹시라도 외부 PortOne으로 요청이 나가지 않게 한다
// 운영 프로필은 초대 링크 주소에 localhost를 허용하지 않으므로 https 주소를 준다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moion.identity.route=TEST_CHANNEL",
        "moion.identity.portone.store-id=store-test",
        "moion.identity.portone.channel-key=channel-test",
        "moion.identity.portone.api-secret=secret-test",
        "moion.identity.portone.base-url=http://127.0.0.1:9",
        "moion.invite.public-base-url=https://moion.test"
})
@Import(TestcontainersConfiguration.class)
@ActiveProfiles({"demo", "prod"})
class DemoPageBlockedInProdTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private Environment environment;

    @Test
    @DisplayName("demo와 prod가 함께 켜지면 시연 설정 빈이 없고, 화면·스크립트·스타일 파일 GET이 모두 403")
    void blocksDemoPathWhenProdIsActive() {
        // 전제 확인: 두 프로필이 실제로 함께 켜져 있는가? 하나라도 빠지면 이 테스트는 다른 상황을 검사하게 된다
        assertThat(List.of(environment.getActiveProfiles())).contains("demo", "prod");

        // "demo & !prod" 표현식이 맞으면 두 설정 클래스 모두 등록되지 않는다
        assertThat(context.getBeansOfType(DemoStaticResourceConfig.class)).isEmpty();
        assertThat(context.getBeansOfType(DemoSecurityConfig.class)).isEmpty();

        // 시연 설정이 없으니 /demo/** 는 기본 보안 체인이 맡고, 익명 요청은 403으로 막힌다
        BrowserSession browser = new BrowserSession(port);
        assertThat(browser.get("/demo/signup.html").status()).isEqualTo(403);
        assertThat(browser.get("/demo/signup.js").status()).isEqualTo(403);
        assertThat(browser.get("/demo/demo.css").status()).isEqualTo(403);
    }
}

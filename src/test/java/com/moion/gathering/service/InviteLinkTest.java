package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.gathering.config.InviteConfig;
import java.net.URI;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

// 토큰 발급과 공유 주소 조립, 기준 주소 설정 규칙. DB와 내장 서버는 띄우지 않는다
class InviteLinkTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(InviteConfig.class, InviteLinkUrlFactory.class);

    @Test
    @DisplayName("토큰은 32바이트를 URL 안전 문자 43자로 만들고 매번 다르다")
    void generatesUrlSafeToken() {
        InviteTokenGenerator generator = new InviteTokenGenerator();
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String token = generator.generate();
            assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]{43}");
            assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
            tokens.add(token);
        }
        assertThat(tokens).hasSize(100);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "https://moion.example, https://moion.example",
            "https://moion.example/, https://moion.example",
            "https://moion.example:8443/, https://moion.example:8443",
            "http://localhost:8080, http://localhost:8080",
            "http://127.0.0.1:8080, http://127.0.0.1:8080",
            "https://localhost, https://localhost"
    })
    @DisplayName("일반 환경: https 주소와 로컬 http 주소를 받고 끝의 '/'를 뗀다")
    void acceptsBaseUrl(String configured, String normalized) {
        assertThat(InviteLinkUrlFactory.normalize(URI.create(configured), false)).isEqualTo(normalized);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "http://moion.example",
            "https://moion.example/app",
            "https://moion.example//",
            "https://moion.example?x=1",
            "https://moion.example/#top",
            "https://user@moion.example",
            "https://moion.example:0",
            "ftp://moion.example",
            "moion.example"
    })
    @DisplayName("일반 환경: http 일반 주소·경로·쿼리·fragment·사용자 정보·잘못된 포트는 거부한다")
    void rejectsBaseUrl(String configured) {
        assertThatThrownBy(() -> InviteLinkUrlFactory.normalize(URI.create(configured), false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(configured);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "http://localhost:8080",
            "http://127.0.0.1:8080",
            "https://localhost",
            "http://moion.example",
            "https://moion.example/app",
            "https://moion.example//",
            "https://moion.example?x=1"
    })
    @DisplayName("운영 프로필: 로컬 주소와 http는 거부한다")
    void rejectsLocalBaseUrlInProd(String configured) {
        assertThatThrownBy(() -> InviteLinkUrlFactory.normalize(URI.create(configured), true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("운영 프로필: https 일반 주소는 받고 끝의 '/'를 뗀다")
    void acceptsHttpsInProd() {
        assertThat(InviteLinkUrlFactory.normalize(URI.create("https://moion.example"), true))
                .isEqualTo("https://moion.example");
        assertThat(InviteLinkUrlFactory.normalize(URI.create("https://moion.example/"), true))
                .isEqualTo("https://moion.example");
    }

    @Test
    @DisplayName("공유 주소는 기준 주소 + /i/ + 토큰이고 같은 토큰이면 같은 주소다")
    void buildsShareUrl() {
        runner.withPropertyValues("moion.invite.public-base-url=https://moion.example/")
                .run(context -> {
                    InviteLinkUrlFactory urls = context.getBean(InviteLinkUrlFactory.class);
                    assertThat(urls.urlOf("AbC_-123")).isEqualTo("https://moion.example/i/AbC_-123");
                    assertThat(urls.urlOf("AbC_-123")).isEqualTo(urls.urlOf("AbC_-123"));
                });
    }

    @Test
    @DisplayName("기준 주소가 없거나 규칙에 어긋나면 기동하지 않는다")
    void failsStartupOnInvalidBaseUrl() {
        runner.run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("moion.invite.public-base-url=http://moion.example")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("prod가 다른 프로필과 함께 켜져도 로컬 주소로는 기동하지 않고 https 주소로는 기동한다")
    void appliesProdRuleWithOtherProfiles() {
        ApplicationContextRunner prod = runner.withInitializer(
                context -> context.getEnvironment().setActiveProfiles("demo", "prod"));
        prod.withPropertyValues("moion.invite.public-base-url=http://localhost:8080")
                .run(context -> assertThat(context).hasFailed());
        prod.withPropertyValues("moion.invite.public-base-url=https://moion.test")
                .run(context -> assertThat(context.getBean(InviteLinkUrlFactory.class).urlOf("t"))
                        .isEqualTo("https://moion.test/i/t"));
    }
}

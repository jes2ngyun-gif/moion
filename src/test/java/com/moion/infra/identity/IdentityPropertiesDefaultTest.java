package com.moion.infra.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

// 설정 값을 주입하지 않았을 때의 기본값을 확인한다
class IdentityPropertiesDefaultTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesOnly.class);

    @Test
    @DisplayName("PortOne 기본 주소는 https 스킴과 호스트가 있는 절대 URI다")
    void defaultBaseUrlIsAbsoluteHttpsUri() {
        runner.run(context -> {
            String baseUrl = context.getBean(IdentityProperties.class).portone().baseUrl();
            URI uri = URI.create(baseUrl);
            assertThat(uri.isAbsolute()).isTrue();
            assertThat(uri.getScheme()).isEqualTo("https");
            assertThat(uri.getHost()).isEqualTo("api.portone.io");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(IdentityProperties.class)
    static class PropertiesOnly {
    }
}

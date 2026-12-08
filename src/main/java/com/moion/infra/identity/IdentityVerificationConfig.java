package com.moion.infra.identity;

import com.moion.member.domain.AuthRoute;
import com.moion.member.service.IdentityVerificationProvider;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

// 설정한 경로의 어댑터 하나만 등록하고, 조건이 맞지 않으면 기동을 멈춘다.
// 외부 조회가 실패해도 MOCK으로 넘어가는 경로는 없다(MOCK 빈 자체가 없다)
@Configuration
@EnableConfigurationProperties(IdentityProperties.class)
public class IdentityVerificationConfig {

    @Bean
    public IdentityVerificationProvider identityVerificationProvider(IdentityProperties properties,
                                                                     Environment environment) {
        if (properties.route() == null) {
            throw new IllegalStateException("moion.identity.route를 MOCK 또는 TEST_CHANNEL로 설정해야 합니다.");
        }
        if (properties.route() == AuthRoute.MOCK) {
            checkMockAllowed(environment);
            return new MockIdentityVerificationProvider();
        }
        checkPortOneSettings(properties.portone());
        return new PortOneIdentityVerificationProvider(properties.portone());
    }

    // MOCK은 test 또는 demo 프로필에서만. prod가 함께 켜져 있으면 거부한다
    private void checkMockAllowed(Environment environment) {
        List<String> profiles = List.of(environment.getActiveProfiles());
        if (profiles.contains("prod")) {
            throw new IllegalStateException("운영(prod) 프로필에서는 MOCK 본인인증을 사용할 수 없습니다.");
        }
        if (!profiles.contains("test") && !profiles.contains("demo")) {
            throw new IllegalStateException("MOCK 본인인증은 test 또는 demo 프로필에서만 사용할 수 있습니다.");
        }
    }

    private void checkPortOneSettings(IdentityProperties.PortOne portone) {
        if (isBlank(portone.storeId()) || isBlank(portone.channelKey()) || isBlank(portone.apiSecret())) {
            throw new IllegalStateException(
                    "TEST_CHANNEL에는 moion.identity.portone.store-id, channel-key, api-secret이 필요합니다.");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

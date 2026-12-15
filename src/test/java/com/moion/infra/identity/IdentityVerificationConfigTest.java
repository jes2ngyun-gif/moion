package com.moion.infra.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.member.service.IdentityVerificationProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

// DB 없이 설정 클래스만 올려 환경별 어댑터 선택과 기동 실패를 확인한다
class IdentityVerificationConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(IdentityVerificationConfig.class);

    @Test
    @DisplayName("운영(prod) 프로필에서 MOCK을 고르면 기동에 실패한다")
    void rejectsMockInProduction() {
        runner.withPropertyValues("spring.profiles.active=prod", "moion.identity.route=MOCK")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("prod");
                });
    }

    @Test
    @DisplayName("demo와 prod가 함께 켜진 상태에서 MOCK을 고르면 기동에 실패한다")
    void rejectsMockWithDemoAndProduction() {
        // demo가 있어도 prod가 함께 있으면 운영 보호 규칙이 먼저다. 프로필 순서를 바꿔도 결과는 같아야 한다
        for (String profiles : new String[]{"demo,prod", "prod,demo"}) {
            runner.withPropertyValues("spring.profiles.active=" + profiles, "moion.identity.route=MOCK")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("prod");
                    });
        }
    }

    @Test
    @DisplayName("test·demo 프로필이 아니면 MOCK을 고를 수 없다")
    void rejectsMockWithoutTestOrDemoProfile() {
        runner.withPropertyValues("moion.identity.route=MOCK")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("test 프로필에서 MOCK을 명시하면 모의 어댑터 하나만 등록된다")
    void createsMockInTest() {
        runner.withPropertyValues("spring.profiles.active=test", "moion.identity.route=MOCK")
                .run(context -> {
                    assertThat(context).hasSingleBean(IdentityVerificationProvider.class);
                    assertThat(context.getBean(IdentityVerificationProvider.class))
                            .isInstanceOf(MockIdentityVerificationProvider.class);
                });
    }

    @Test
    @DisplayName("TEST_CHANNEL에는 PortOne 어댑터만 등록되고 모의 어댑터는 컨텍스트에 없다")
    void createsOnlyPortOneForTestChannel() {
        runner.withPropertyValues("spring.profiles.active=test", "moion.identity.route=TEST_CHANNEL",
                        "moion.identity.portone.store-id=store-test",
                        "moion.identity.portone.channel-key=channel-test",
                        "moion.identity.portone.api-secret=secret-test")
                .run(context -> {
                    assertThat(context).hasSingleBean(IdentityVerificationProvider.class);
                    assertThat(context).doesNotHaveBean(MockIdentityVerificationProvider.class);
                    assertThat(context.getBean(IdentityVerificationProvider.class))
                            .isInstanceOf(PortOneIdentityVerificationProvider.class);
                });
    }

    @Test
    @DisplayName("TEST_CHANNEL에 상점 ID·채널 키·API 시크릿 중 하나라도 없으면 기동에 실패한다")
    void requiresPortOneSettings() {
        runner.withPropertyValues("moion.identity.route=TEST_CHANNEL",
                        "moion.identity.portone.store-id=store-test",
                        "moion.identity.portone.channel-key=channel-test")
                .run(context -> assertThat(context).hasFailed());
    }
}

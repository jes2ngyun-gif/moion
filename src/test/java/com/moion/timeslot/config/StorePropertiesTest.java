package com.moion.timeslot.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

// 매장 ID 설정만 올리는 작은 컨텍스트. DB와 내장 서버는 띄우지 않는다
class StorePropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(StoreConfig.class);

    @ParameterizedTest(name = "moion.store.id={0}이면 기동하지 않는다")
    @ValueSource(strings = {"0", "-1"})
    @DisplayName("매장 ID가 0 이하이면 기동을 거부한다")
    void rejectsNonPositiveId(String id) {
        runner.withPropertyValues("moion.store.id=" + id)
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest(name = "moion.store.id={0}")
    @ValueSource(strings = {"1", "900001"})
    @DisplayName("양수 매장 ID는 그대로 바인딩한다")
    void bindsPositiveId(String id) {
        runner.withPropertyValues("moion.store.id=" + id)
                .run(context -> assertThat(context.getBean(StoreProperties.class).id())
                        .isEqualTo(Long.parseLong(id)));
    }
}

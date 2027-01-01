package com.moion.gathering.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.global.api.InvalidInputException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CreateStoreRequestTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("버전은 1부터 Integer 최댓값까지 받는다")
    void acceptsRevisionRange() {
        assertThat(CreateStoreRequest.from(JSON.readTree("{\"draftRevision\":1}")).draftRevision()).isEqualTo(1);
        assertThat(CreateStoreRequest.from(JSON.readTree("{\"draftRevision\":2147483647}")).draftRevision())
                .isEqualTo(Integer.MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "[7]", "7", "{}", "{\"draftRevision\":null}", "{\"draftRevision\":0}",
            "{\"draftRevision\":-1}", "{\"draftRevision\":2147483648}", "{\"draftRevision\":7.0}",
            "{\"draftRevision\":\"7\"}", "{\"draftRevision\":true}"})
    @DisplayName("객체가 아니거나 버전이 양의 정수가 아니면 거부한다")
    void rejectsInvalidRevision(String body) {
        assertInvalid(body, "draftRevision");
    }

    @Test
    @DisplayName("회원, 금액처럼 정하지 않은 값을 함께 보내면 무시하지 않고 거부한다")
    void rejectsUnknownField() {
        assertInvalid("{\"draftRevision\":7,\"memberId\":1}", "memberId");
        assertInvalid("{\"totalAmount\":100000,\"draftRevision\":7}", "totalAmount");
    }

    private static void assertInvalid(String body, String field) {
        assertThatThrownBy(() -> CreateStoreRequest.from(JSON.readTree(body)))
                .isInstanceOfSatisfying(InvalidInputException.class,
                        e -> assertThat(e.getField()).isEqualTo(field));
    }
}

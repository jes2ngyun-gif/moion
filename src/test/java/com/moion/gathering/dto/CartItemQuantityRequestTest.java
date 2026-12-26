package com.moion.gathering.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.global.api.InvalidInputException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CartItemQuantityRequestTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("1부터 2,147,483,647까지의 정수를 받는다")
    void acceptsPositiveInt() {
        assertThat(parse("{\"quantity\":6,\"draftRevision\":7}")).isEqualTo(new CartItemQuantityRequest(6, 7));
        assertThat(parse("{\"draftRevision\":2147483647,\"quantity\":2147483647}"))
                .isEqualTo(new CartItemQuantityRequest(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "6.0", "6.5", "\"6\"", "true", "null", "[6]", "2147483648",
            "99999999999999999999"})
    @DisplayName("0·음수·소수·문자열 숫자·불리언·null·범위 초과는 어느 필드가 틀렸는지 알려 주며 거부한다")
    void rejectsOtherValues(String value) {
        assertRejected("{\"quantity\":" + value + ",\"draftRevision\":7}", "quantity");
        assertRejected("{\"quantity\":6,\"draftRevision\":" + value + "}", "draftRevision");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{}|quantity",
            "{\"draftRevision\":7}|quantity",
            "{\"quantity\":6}|draftRevision",
            "[]|quantity",
            "6|quantity",
            "null|quantity",
            "{\"quantity\":6,\"draftRevision\":7,\"memberId\":1}|memberId",
            "{\"quantity\":6,\"draftRevision\":7,\"unitPrice\":1}|unitPrice"})
    @DisplayName("필드가 빠지거나, 객체가 아니거나, 회원 번호·단가를 함께 보내면 거부한다")
    void rejectsWrongShape(String body, String field) {
        assertRejected(body, field);
    }

    private static void assertRejected(String body, String field) {
        assertThatThrownBy(() -> parse(body))
                .isInstanceOfSatisfying(InvalidInputException.class, e -> assertThat(e.getField()).isEqualTo(field));
    }

    private static CartItemQuantityRequest parse(String body) {
        return CartItemQuantityRequest.from(JSON.readTree(body));
    }
}

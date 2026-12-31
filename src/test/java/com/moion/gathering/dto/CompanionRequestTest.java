package com.moion.gathering.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.gathering.domain.CompanionComposition;
import com.moion.global.api.InvalidInputException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class CompanionRequestTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("0몫과 1몫의 개수만 센다. 순서가 달라도 같은 구성이고, 빈 목록은 동반인 0명이다")
    void countsCompanions() {
        assertThat(parse(7, "{\"shareUnits\":1},{\"shareUnits\":0},{\"shareUnits\":0}"))
                .isEqualTo(new CompanionRequest(7, new CompanionComposition(3, 1), true));
        assertThat(parse(7, "{\"shareUnits\":0},{\"shareUnits\":1}"))
                .isEqualTo(parse(7, "{\"shareUnits\":1},{\"shareUnits\":0}"));
        assertThat(parse(2_147_483_647, ""))
                .isEqualTo(new CompanionRequest(Integer.MAX_VALUE, new CompanionComposition(0, 0), true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "2", "4294967296", "4294967297", "99999999999999999999999999"})
    @DisplayName("0과 1이 아닌 정수는 형식 오류가 아니라 잘못된 몫으로 표시한다. 큰 수를 잘라 0이나 1로 읽지 않는다")
    void marksOtherIntegers(String value) {
        assertThat(parse(7, "{\"shareUnits\":1},{\"shareUnits\":" + value + "}").validUnits()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0", "0.5", "\"1\"", "true", "null", "[1]", "{}"})
    @DisplayName("몫이 정수가 아니면 몇 번째 동반인이 틀렸는지 알려 주며 거부한다. 앞에 잘못된 몫이 있어도 형식 오류가 먼저다")
    void rejectsWrongUnits(String value) {
        assertRejected("{\"draftRevision\":7,\"companions\":[{\"shareUnits\":1},{\"shareUnits\":2},{\"shareUnits\":"
                + value + "}]}", "companions[2].shareUnits");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "7.0", "\"7\"", "true", "null", "2147483648"})
    @DisplayName("버전은 1부터 2,147,483,647까지의 정수만 받는다")
    void rejectsWrongRevision(String value) {
        assertRejected("{\"draftRevision\":" + value + ",\"companions\":[]}", "draftRevision");
    }

    @Test
    @DisplayName("빠진 필드, 목록이 아닌 값, 회원 번호와 이름처럼 서버가 정하거나 받지 않는 값은 거부한다")
    void rejectsMissingAndUnknownFields() {
        assertRejected("[]", "draftRevision");
        assertRejected("{\"companions\":[]}", "draftRevision");
        assertRejected("{\"draftRevision\":7}", "companions");
        assertRejected("{\"draftRevision\":7,\"companions\":null}", "companions");
        assertRejected("{\"draftRevision\":7,\"companions\":{\"shareUnits\":1}}", "companions");
        assertRejected("{\"draftRevision\":7,\"companions\":[],\"memberId\":43}", "memberId");
        assertRejected("{\"draftRevision\":7,\"companions\":[null]}", "companions[0]");
        assertRejected("{\"draftRevision\":7,\"companions\":[{}]}", "companions[0].shareUnits");
        assertRejected("{\"draftRevision\":7,\"companions\":[{\"shareUnits\":1,\"name\":\"아이\"}]}",
                "companions[0].name");
        assertThatThrownBy(() -> CompanionRequest.from(null)).isInstanceOf(InvalidInputException.class);
    }

    private static CompanionRequest parse(int revision, String companions) {
        return CompanionRequest.from(JSON.readTree(
                "{\"draftRevision\":" + revision + ",\"companions\":[" + companions + "]}"));
    }

    private static void assertRejected(String body, String field) {
        assertThatThrownBy(() -> CompanionRequest.from(JSON.readTree(body)))
                .isInstanceOfSatisfying(InvalidInputException.class, e -> assertThat(e.getField()).isEqualTo(field));
    }
}

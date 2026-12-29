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
import tools.jackson.databind.node.ObjectNode;

class AmountConfirmationRequestTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String VALID = "{\"draftRevision\":7,\"timeSlotId\":5,\"amount\":20000,\"confirmAmount\":true}";

    @Test
    @DisplayName("동의는 빼도 되고, 빼면 동의하지 않은 것으로 읽는다. 0원과 가장 큰 정수도 받는다")
    void acceptsValidValues() {
        assertThat(parse(VALID)).isEqualTo(new AmountConfirmationRequest(7, 5, 20_000, true, false));
        assertThat(parse(with("agreeToShareExclusion", "true")))
                .isEqualTo(new AmountConfirmationRequest(7, 5, 20_000, true, true));
        assertThat(parse(with("confirmAmount", "false")).confirmAmount()).isFalse();
        assertThat(parse(with("amount", "0")).amount()).isZero();
        assertThat(parse(with("amount", "9223372036854775807")).amount()).isEqualTo(Long.MAX_VALUE);
        assertThat(parse(with("draftRevision", "2147483647")).draftRevision()).isEqualTo(Integer.MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "7.0", "7.5", "\"7\"", "true", "null", "[7]", "9223372036854775808"})
    @DisplayName("버전·회차·금액의 음수·소수·문자열 숫자·불리언·null·범위 초과는 어느 필드가 틀렸는지 알려 주며 거부한다")
    void rejectsWrongNumbers(String value) {
        for (String field : new String[] {"draftRevision", "timeSlotId", "amount"}) {
            assertRejected(with(field, value), field);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "1", "0", "null", "[true]"})
    @DisplayName("확인과 동의는 true와 false만 받는다. 문자열·숫자·null을 체크한 것으로 바꿔 받지 않는다")
    void rejectsWrongBooleans(String value) {
        assertRejected(with("confirmAmount", value), "confirmAmount");
        assertRejected(with("agreeToShareExclusion", value), "agreeToShareExclusion");
    }

    @ParameterizedTest
    @CsvSource({"draftRevision,0", "draftRevision,2147483648", "timeSlotId,0", "memberId,43", "reason,1"})
    @DisplayName("0번 버전·회차와 int를 넘는 버전, 서버가 정하는 값을 함께 보낸 요청을 거부한다")
    void rejectsOutOfRangeAndUnknown(String field, String value) {
        assertRejected(with(field, value), field);
    }

    @Test
    @DisplayName("필수 값이 빠지거나 객체가 아니면 거부한다")
    void rejectsMissing() {
        for (String field : new String[] {"draftRevision", "timeSlotId", "amount", "confirmAmount"}) {
            ObjectNode body = (ObjectNode) JSON.readTree(VALID);
            body.remove(field);
            assertRejected(body.toString(), field);
        }
        assertRejected("[]", "draftRevision");
        assertRejected("null", "draftRevision");
    }

    // 정상 요청에서 한 필드의 값만 바꾸거나 더한다
    private static String with(String field, String value) {
        ObjectNode body = (ObjectNode) JSON.readTree(VALID);
        body.set(field, JSON.readTree(value));
        return body.toString();
    }

    private static void assertRejected(String body, String field) {
        assertThatThrownBy(() -> parse(body))
                .isInstanceOfSatisfying(InvalidInputException.class, e -> assertThat(e.getField()).isEqualTo(field));
    }

    private static AmountConfirmationRequest parse(String body) {
        return AmountConfirmationRequest.from(JSON.readTree(body));
    }
}

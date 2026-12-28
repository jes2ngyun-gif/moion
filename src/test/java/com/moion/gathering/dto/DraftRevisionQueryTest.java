package com.moion.gathering.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.global.api.InvalidInputException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DraftRevisionQueryTest {

    @ParameterizedTest
    @CsvSource({
            "draftRevision=1, 1",
            "draftRevision=2147483647, 2147483647",
            "draftRevision=%37, 7",
            "%64raftRevision=7, 7",
            "page=1&draftRevision=7&sort, 7",
            "memo=a%26draftRevision=8&draftRevision=7, 7"})
    @DisplayName("주소에서 버전 하나를 읽는다. 이름과 값은 한 번만 디코딩하고, 다른 값 안의 %26은 구분자로 보지 않는다")
    void readsOneRevision(String query, int expected) {
        assertThat(DraftRevisionQuery.parse(query)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"page=1", "DraftRevision=7", "draftRevision", "draftRevision=",
            "draftRevision=7&draftRevision=7", "draftRevision=7&%64raftRevision=8", "draftRevision=7&draftRevision="})
    @DisplayName("버전이 없거나 비었거나 두 번 이상이면 거부한다. 같은 값이 두 번이어도 거부한다")
    void rejectsMissingOrRepeated(String query) {
        assertRejected(query);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "+7", "%2B7", "07", "7.0", "7%20", "seven", "2147483648", "99999999999",
            "%2537", "%ZZ", "%"})
    @DisplayName("0·부호·앞자리 0·소수·공백·문자·범위 초과·두 번 인코딩한 값·잘못된 퍼센트 표기는 거부한다")
    void rejectsOtherValues(String value) {
        assertRejected("draftRevision=" + value);
    }

    private static void assertRejected(String query) {
        assertThatThrownBy(() -> DraftRevisionQuery.parse(query))
                .isInstanceOfSatisfying(InvalidInputException.class,
                        e -> assertThat(e.getField()).isEqualTo("draftRevision"));
    }
}

package com.moion.global.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// 오류 응답 JSON의 키 집합. details는 같은 회차 중복 참여에만 나온다
class ApiErrorResponseTest {

    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-18T12:00:00+09:00");

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName("일반 오류와 입력 오류에는 details 키가 없다")
    void omitsDetailsForOtherErrors() {
        JsonNode plain = json.valueToTree(ApiErrorResponse.of(ErrorCode.AUTH_REQUIRED, List.of(), NOW));
        assertThat(plain.propertyNames())
                .containsExactlyInAnyOrder("success", "code", "message", "errors", "timestamp");

        JsonNode invalid = json.valueToTree(ApiErrorResponse.of(ErrorCode.INVALID_INPUT,
                List.of(new FieldErrorItem("timeSlotId", "회차를 선택해 주세요.")), NOW));
        assertThat(invalid.propertyNames())
                .containsExactlyInAnyOrder("success", "code", "message", "errors", "timestamp");
        assertThat(invalid.path("errors").get(0).path("field").asString()).isEqualTo("timeSlotId");
    }

    @Test
    @DisplayName("같은 회차 중복 참여는 details에 본인의 기존 모임 ID 하나만 담는다")
    void writesConflictingGatheringId() {
        JsonNode body = json.valueToTree(
                ApiErrorResponse.slotConflict(ErrorCode.DUPLICATE_SLOT_PARTICIPATION, 10, NOW));

        assertThat(body.propertyNames())
                .containsExactlyInAnyOrder("success", "code", "message", "errors", "timestamp", "details");
        assertThat(body.path("success").asBoolean()).isFalse();
        assertThat(body.path("code").asString()).isEqualTo("DUPLICATE_SLOT_PARTICIPATION");
        assertThat(body.path("message").asString()).isEqualTo("같은 회차에 이미 참여 중인 모임이 있습니다.");
        assertThat(body.path("errors").isEmpty()).isTrue();
        assertThat(body.path("details").propertyNames()).containsExactly("conflictingGatheringId");
        assertThat(body.path("details").path("conflictingGatheringId").asLong()).isEqualTo(10);
    }

    @Test
    @DisplayName("충돌 모임 ID가 양수가 아니면 예외를 만들 수 없다")
    void requiresPositiveConflictId() {
        assertThatThrownBy(() -> new DuplicateSlotParticipationException(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new DuplicateSlotParticipationException(7).getConflictingGatheringId()).isEqualTo(7);
    }
}

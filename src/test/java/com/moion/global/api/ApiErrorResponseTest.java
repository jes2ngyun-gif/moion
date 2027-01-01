package com.moion.global.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// 오류 응답 JSON의 키 집합. details는 추가 안내가 있는 오류에만 나온다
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
    @DisplayName("결제할 수 없는 금액은 회원 ID와 최소 금액을 담는다. 최소 금액을 모르면 키를 빼지 않고 null로 준다")
    void keepsUnknownMinimumAsNull() {
        JsonNode body = json.valueToTree(ApiErrorResponse.withDetails(ErrorCode.PAYER_AMOUNT_TOO_LOW,
                "직접 정한 문구", new ErrorDetails.PayerAmounts(List.of(42L, 43L), null), NOW));

        assertThat(body.path("message").asString()).isEqualTo("직접 정한 문구");
        assertThat(body.path("errors").isEmpty()).isTrue();
        assertThat(body.path("details").toString())
                .isEqualTo("{\"ineligibleMemberIds\":[42,43],\"minimumChargeAmount\":null}");
    }

    @Test
    @DisplayName("충돌한 회원, 마지막 요청 가능 시각, 선주문할 수 없는 메뉴는 각각 정해진 키 하나만 담는다")
    void writesOneKeyForEachDetail() {
        JsonNode members = json.valueToTree(ApiErrorResponse.withDetails(ErrorCode.DUPLICATE_SLOT_PARTICIPATION,
                "문구", new ErrorDetails.ConflictingMembers(List.of(43L, 46L)), NOW));
        assertThat(members.path("details").toString()).isEqualTo("{\"conflictingMemberIds\":[43,46]}");

        JsonNode window = json.valueToTree(ApiErrorResponse.withDetails(ErrorCode.REQUEST_WINDOW_CLOSED,
                "문구", new ErrorDetails.RequestWindowEnd(NOW), NOW));
        assertThat(window.path("details").propertyNames()).containsExactly("lastRequestAt");

        JsonNode menus = json.valueToTree(ApiErrorResponse.withDetails(ErrorCode.MENU_NOT_PREORDERABLE,
                "문구", new ErrorDetails.UnavailableMenus(List.of(new ErrorDetails.UnavailableMenu(8, "삼겹살 1인분"),
                        new ErrorDetails.UnavailableMenu(12, "육회"))), NOW));
        assertThat(menus.path("details").toString()).isEqualTo("{\"unavailableMenus\":"
                + "[{\"menuId\":8,\"name\":\"삼겹살 1인분\"},{\"menuId\":12,\"name\":\"육회\"}]}");
    }

    @Test
    @DisplayName("성공 코드는 따로 정하지 않으면 OK다")
    void keepsDefaultSuccessCode() {
        assertThat(ApiResponse.ok("조회했습니다.", 1)).isEqualTo(new ApiResponse<>(true, "OK", "조회했습니다.", 1));
        assertThat(ApiResponse.success("STORE_REQUEST_CREATED", "접수했습니다.", 1).code())
                .isEqualTo("STORE_REQUEST_CREATED");
    }

    @Test
    @DisplayName("충돌 모임 ID가 양수가 아니면 예외를 만들 수 없다")
    void requiresPositiveConflictId() {
        assertThatThrownBy(() -> new DuplicateSlotParticipationException(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new DuplicateSlotParticipationException(7).getConflictingGatheringId()).isEqualTo(7);
    }
}

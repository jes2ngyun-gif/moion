package com.moion.gathering.dto;

import com.moion.global.api.InvalidInputException;
import tools.jackson.databind.JsonNode;

// 메뉴 한 종류의 최종 수량과, 화면에서 본 분담안(주문 내용) 버전
public record CartItemQuantityRequest(int quantity, int draftRevision) {

    private static final String QUANTITY = "quantity";
    private static final String DRAFT_REVISION = "draftRevision";
    private static final String UNKNOWN_FIELD = "수량과 분담안(주문 내용) 버전 외의 값은 보낼 수 없습니다.";
    private static final String QUANTITY_INVALID = "수량은 1 이상의 정수로 입력해 주세요.";
    private static final String REVISION_INVALID = "올바른 분담안(주문 내용) 버전을 입력해 주세요.";

    // 객체인지 -> 추가 필드 -> 필드별 누락·타입·범위 순서로 본다. 회원 번호나 단가를 보내면 무시하지 않고 거부한다
    public static CartItemQuantityRequest from(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidInputException(QUANTITY, UNKNOWN_FIELD);
        }
        for (String name : body.propertyNames()) {
            if (!QUANTITY.equals(name) && !DRAFT_REVISION.equals(name)) {
                throw new InvalidInputException(name, UNKNOWN_FIELD);
            }
        }
        return new CartItemQuantityRequest(
                positiveInt(body.get(QUANTITY), QUANTITY, QUANTITY_INVALID),
                positiveInt(body.get(DRAFT_REVISION), DRAFT_REVISION, REVISION_INVALID));
    }

    // "6"같은 문자열 숫자, 6.0같은 실수, true를 정수로 바꿔 받지 않는다. null은 정수가 아니라서 여기서 걸린다
    private static int positiveInt(JsonNode value, String field, String reason) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() <= 0) {
            throw new InvalidInputException(field, reason);
        }
        return value.intValue();
    }
}

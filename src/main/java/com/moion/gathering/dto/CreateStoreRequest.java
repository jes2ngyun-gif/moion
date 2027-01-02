package com.moion.gathering.dto;

import com.moion.global.api.InvalidInputException;
import tools.jackson.databind.JsonNode;

// 예약자가 최종 확인 화면에서 본 분담안(주문 내용) 버전. 금액, 회차, 회원은 서버가 정하므로 받지 않는다
public record CreateStoreRequest(int draftRevision) {

    private static final String DRAFT_REVISION = "draftRevision";
    private static final String UNKNOWN_FIELD = "분담안(주문 내용) 버전 외의 값은 보낼 수 없습니다.";
    private static final String REVISION_INVALID = "올바른 분담안(주문 내용) 버전을 입력해 주세요.";

    public static CreateStoreRequest from(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidInputException(DRAFT_REVISION, REVISION_INVALID);
        }
        for (String name : body.propertyNames()) {
            if (!DRAFT_REVISION.equals(name)) {
                throw new InvalidInputException(name, UNKNOWN_FIELD);
            }
        }
        // "7", 7.0, true를 7로 바꿔 받지 않는다. null은 정수가 아니라서 여기서 걸린다
        JsonNode value = body.get(DRAFT_REVISION);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() <= 0) {
            throw new InvalidInputException(DRAFT_REVISION, REVISION_INVALID);
        }
        return new CreateStoreRequest(value.intValue());
    }
}

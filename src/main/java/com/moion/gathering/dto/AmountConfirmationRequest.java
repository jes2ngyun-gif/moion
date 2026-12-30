package com.moion.gathering.dto;

import com.moion.global.api.InvalidInputException;
import tools.jackson.databind.JsonNode;

import java.util.Set;

// 최종 확인 화면에서 본 버전·회차·금액과, 본인이 직접 누른 확인·동의
public record AmountConfirmationRequest(int draftRevision, long timeSlotId, long amount, boolean confirmAmount,
                                        boolean agreeToShareExclusion) {

    private static final String DRAFT_REVISION = "draftRevision";
    private static final String TIME_SLOT_ID = "timeSlotId";
    private static final String AMOUNT = "amount";
    private static final String CONFIRM_AMOUNT = "confirmAmount";
    private static final String AGREE = "agreeToShareExclusion";
    private static final Set<String> FIELDS = Set.of(DRAFT_REVISION, TIME_SLOT_ID, AMOUNT, CONFIRM_AMOUNT, AGREE);

    private static final String UNKNOWN_FIELD = "금액 확인에 필요한 값만 보낼 수 있습니다.";
    private static final String REVISION_INVALID = "올바른 분담안(주문 내용) 버전을 입력해 주세요.";
    private static final String SLOT_INVALID = "올바른 회차 번호를 입력해 주세요.";
    private static final String AMOUNT_INVALID = "금액은 0 이상의 정수로 입력해 주세요.";
    private static final String BOOLEAN_INVALID = "true 또는 false로 입력해 주세요.";

    // 동의는 필요한 사람만 보내므로 빼도 된다. 빠지면 동의하지 않은 것으로 본다
    // 필드가 있는데 값이 null이면 빠진 것과 다르다. 잘못된 값으로 거부한다
    public static AmountConfirmationRequest from(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidInputException(DRAFT_REVISION, UNKNOWN_FIELD);
        }
        for (String name : body.propertyNames()) {
            if (!FIELDS.contains(name)) {
                throw new InvalidInputException(name, UNKNOWN_FIELD);
            }
        }
        long revision = integer(body, DRAFT_REVISION, 1, Integer.MAX_VALUE, REVISION_INVALID);
        return new AmountConfirmationRequest((int) revision,
                integer(body, TIME_SLOT_ID, 1, Long.MAX_VALUE, SLOT_INVALID),
                integer(body, AMOUNT, 0, Long.MAX_VALUE, AMOUNT_INVALID),
                bool(body, CONFIRM_AMOUNT),
                body.has(AGREE) && bool(body, AGREE));
    }

    // "20000"같은 문자열 숫자와 20000.0 같은 실수를 정수로 바꿔 받지 않는다
    private static long integer(JsonNode body, String field, long min, long max, String reason) {
        JsonNode value = body.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < min || value.longValue() > max) {
            throw new InvalidInputException(field, reason);
        }
        return value.longValue();
    }

    // "true"나 1을 체크한 것으로 받아 주지 않는다
    private static boolean bool(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isBoolean()) {
            throw new InvalidInputException(field, BOOLEAN_INVALID);
        }
        return value.booleanValue();
    }
}

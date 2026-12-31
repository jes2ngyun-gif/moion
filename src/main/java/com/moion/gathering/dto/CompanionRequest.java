package com.moion.gathering.dto;

import com.moion.gathering.domain.CompanionComposition;
import com.moion.global.api.InvalidInputException;
import java.math.BigInteger;
import java.util.Set;
import tools.jackson.databind.JsonNode;

// 화면에서 본 버전과, 본인을 뺀 내 동반인 전체. validUnits가 false면 0과 1이 아닌 몫이 섞여 있다
public record CompanionRequest(int draftRevision, CompanionComposition companions, boolean validUnits) {

    private static final String DRAFT_REVISION = "draftRevision";
    private static final String COMPANIONS = "companions";
    private static final String SHARE_UNITS = "shareUnits";
    private static final Set<String> FIELDS = Set.of(DRAFT_REVISION, COMPANIONS);
    private static final Set<String> COMPANION_FIELDS = Set.of(SHARE_UNITS);

    private static final String UNKNOWN_FIELD = "동반인 구성에 필요한 값만 보낼 수 있습니다.";
    private static final String REVISION_INVALID = "올바른 분담안(주문 내용) 버전을 입력해 주세요.";
    private static final String COMPANIONS_INVALID = "동반인 목록을 입력해 주세요.";
    private static final String UNITS_INVALID = "분담 몫은 정수로 입력해 주세요.";

    // 형식이 틀린 값은 여기서 바로 거부한다. 정수지만 0과 1이 아닌 몫은 표시만 해 두고, 모임과 버전을 확인한 뒤에 거부한다
    public static CompanionRequest from(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidInputException(DRAFT_REVISION, UNKNOWN_FIELD);
        }
        requireKnownFields(body, FIELDS, "");
        int draftRevision = revision(body.get(DRAFT_REVISION));
        JsonNode companions = body.get(COMPANIONS);
        if (companions == null || !companions.isArray()) {
            throw new InvalidInputException(COMPANIONS, COMPANIONS_INVALID);
        }

        int oneCount = 0;
        boolean validUnits = true;
        for (int i = 0; i < companions.size(); i++) {
            BigInteger units = shareUnits(companions.get(i), COMPANIONS + "[" + i + "]");
            if (units.equals(BigInteger.ONE)) {
                oneCount++;
            } else if (!units.equals(BigInteger.ZERO)) {
                validUnits = false;
            }
        }
        return new CompanionRequest(draftRevision,
                new CompanionComposition(companions.size(), oneCount), validUnits);
    }

    // int로 바로 바꾸면 4294967297 같은 큰 수가 잘려 1이 된다. 잘리지 않는 BigInteger로 읽는다
    private static BigInteger shareUnits(JsonNode companion, String position) {
        if (!companion.isObject()) {
            throw new InvalidInputException(position, COMPANIONS_INVALID);
        }
        requireKnownFields(companion, COMPANION_FIELDS, position + ".");
        JsonNode units = companion.get(SHARE_UNITS);
        if (units == null || !units.isIntegralNumber()) {
            throw new InvalidInputException(position + "." + SHARE_UNITS, UNITS_INVALID);
        }
        return units.bigIntegerValue();
    }

    private static int revision(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) {
            throw new InvalidInputException(DRAFT_REVISION, REVISION_INVALID);
        }
        return value.intValue();
    }

    // 회원 번호나 금액을 함께 보내도 무시하지 않고 거부한다. 누구의 동반인인지는 세션으로만 정한다
    private static void requireKnownFields(JsonNode object, Set<String> allowed, String prefix) {
        for (String name : object.propertyNames()) {
            if (!allowed.contains(name)) {
                throw new InvalidInputException(prefix + name, UNKNOWN_FIELD);
            }
        }
    }
}

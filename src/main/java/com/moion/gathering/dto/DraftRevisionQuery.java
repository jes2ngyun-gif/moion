package com.moion.gathering.dto;

import com.moion.global.api.InvalidInputException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

// 주소의 ? 뒤에서 분담안(주문 내용) 버전을 꺼낸다. 예: draftRevision=7
// @RequestParam은 DELETE의 폼 본문까지 섞어 읽어서, 본문에 적힌 버전을 주소의 버전으로 착각할 수 있다
public final class DraftRevisionQuery {

    private static final String DRAFT_REVISION = "draftRevision";
    private static final String REVISION_INVALID = "올바른 분담안(주문 내용) 버전을 입력해 주세요.";

    private DraftRevisionQuery() {
    }

    // 버전이 정확히 하나이고 1 이상의 정수일 때만 받는다. 같은 값을 두 번 보내도 거부한다
    public static int parse(String rawQuery) {
        List<String> revisions = new ArrayList<>();
        if (rawQuery != null) {
            // 먼저 나누고 나중에 디코딩한다. 순서를 바꾸면 값에 들어 있던 %26까지 구분자 &로 읽는다
            for (String pair : rawQuery.split("&")) {
                String[] nameAndValue = pair.split("=", 2);
                String name = decode(nameAndValue[0]);
                String value = nameAndValue.length == 2 ? decode(nameAndValue[1]) : "";
                if (DRAFT_REVISION.equals(name)) {
                    revisions.add(value);
                }
            }
        }
        if (revisions.size() != 1 || !revisions.get(0).matches("[1-9][0-9]{0,9}")) {
            throw invalid();
        }
        try {
            return Integer.parseInt(revisions.get(0));
        } catch (NumberFormatException overflow) {
            throw invalid();
        }
    }

    // %37은 7이다. 한 번만 바꾸고, %ZZ처럼 잘못된 표기는 거부한다
    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException broken) {
            throw invalid();
        }
    }

    private static InvalidInputException invalid() {
        return new InvalidInputException(DRAFT_REVISION, REVISION_INVALID);
    }
}

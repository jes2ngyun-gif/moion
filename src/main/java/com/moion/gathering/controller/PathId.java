package com.moion.gathering.controller;

import com.moion.global.api.InvalidInputException;

// 경로의 번호는 1 이상의 Long만 받는다. 문자열로 받아 "+1", "01", "1.0"을 숫자로 바꿔 주지 않는다
final class PathId {

    private PathId() {
    }

    static long gathering(String value) {
        return parse(value, "gatheringId", "올바른 모임 번호를 입력해 주세요.");
    }

    static long menu(String value) {
        return parse(value, "menuId", "올바른 메뉴 번호를 입력해 주세요.");
    }

    private static long parse(String value, String field, String reason) {
        if (!value.matches("[1-9][0-9]{0,18}")) {
            throw new InvalidInputException(field, reason);
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            throw new InvalidInputException(field, reason);
        }
    }
}

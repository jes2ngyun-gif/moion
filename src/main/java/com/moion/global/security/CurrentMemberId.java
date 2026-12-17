package com.moion.global.security;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;

// 로그인 때 세션에 저장한 회원 번호 문자열을 양의 Long으로 복원. 요청자가 조회 대상을 지정할 수 없다.
public final class CurrentMemberId {

    private CurrentMemberId() {
    }

    public static long parse(String principal) {
        if (principal == null || !principal.matches("[1-9][0-9]{0,18}")) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        try {
            return Long.parseLong(principal);
        } catch (NumberFormatException overflow) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
    }
}

package com.moion.member.service;


import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.global.api.InvalidInputException;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

// 비밀번호 입력 규칙. 같은 글자가 입력 환경에 따라 다른 코드 포인트로 들어와도 같게 다루도록 NFC로 정규화한다
// 가입과 로그인 모두 정규화한 값으로 해시·비교한다. 앞뒤 공백은 지우지 않는다
@Component
public class PasswordPolicy {

    private static final int MIN_CODE_POINTS = 15;
    // BCrypt가 처리하는 최대 길이
    private static final int MAX_UTF8_BYTES = 72;

    public String normalize(String rawPassword) {
        return Normalizer.normalize(rawPassword, Normalizer.Form.NFC);
    }

    // 로그인용 정규화. 가입 때와 같은 NFC 변환을 거쳐야 같은 비밀번호가 같은 해시와 비교된다
    // 가입 시 길이 하한을 로그인에 다시 적용하지 않는다. BCrypt가 비교할 수 없는 입력만 거부한다.
    public String normalizeForLogin(String rawPassword) {
        String value = normalize(rawPassword);
        // 72바이트를 넘는 값은 가입 때 저장될 수 없던 비밀번호다. BCrypt에 넘기지 않고 여기서 끝낸다
        // 입력 오류(400)로 따로 알리지 않고 다른 로그인 실패와 같은 401로 맞춘다
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(value)
                || value.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) {
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        return value;
    }

    // 정규화한 값으로 길이를 검사하고, 통과하면 그 값을 돌려준다. 해시는 반드시 돌려받은 값으로 한다
    public String validateForSignup(String rawPassword) {
        String password = normalize(rawPassword);
        if (password.codePointCount(0, password.length()) < MIN_CODE_POINTS) {
            throw new InvalidInputException("password", "비밀번호는 15자 이상입니다.");
        }
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(password)) {
            throw new InvalidInputException("password", "비밀번호에 올바르지 않은 문자가 포함되어 있습니다.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) {
            throw new InvalidInputException("password", "비밀번호는 UTF-8 기준 72바이트 이하여야 합니다.");
        }
        return password;
    }
}

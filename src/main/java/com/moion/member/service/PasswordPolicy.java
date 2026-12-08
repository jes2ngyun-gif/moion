package com.moion.member.service;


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

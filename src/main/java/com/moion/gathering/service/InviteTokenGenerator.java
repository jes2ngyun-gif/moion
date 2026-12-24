package com.moion.gathering.service;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

// 초대 토큰: 예측할 수 없는 32바이트를 URL에 그대로 쓸 수 있는 43자로 바꾼다
@Component
public class InviteTokenGenerator {

    static final int TOKEN_BYTES = 32;
    // generate()가 만드는 모양. 이 모양이 아니면 발급한 적 없는 토큰
    private static final Pattern ISSUED_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        // '+', '/', '=' 없이 영문·숫자·'-'·'_'만 쓴다. 대소문자를 구분
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // 공백을 지우거나 대소문자를 바꿔 맞춰 보지 않는다. 받은 그대로 본다
    public static boolean hasIssuedFormat(String token) {
        return ISSUED_FORMAT.matcher(token).matches();
    }
}

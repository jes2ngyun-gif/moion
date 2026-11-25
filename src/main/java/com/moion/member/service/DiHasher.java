package com.moion.member.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

// DI 원문은 저장하지 않고 서버 비밀 키로 HMAC-SHA-256을 계산해 소문자 16진수 64자로 저장한다
// 같은 DB를 쓰는 동안 키를 바꾸면 같은 사람을 다른 사람으로 보게 되므로 키를 유지한다
@Component
public class DiHasher {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int MIN_KEY_LENGTH = 32;

    private final SecretKeySpec key;

    public DiHasher(@Value("${moion.identity.di-hash-key:}") String diHashKey) {
        if (diHashKey == null || diHashKey.isBlank() || diHashKey.length() < MIN_KEY_LENGTH) {
            throw new IllegalStateException("moion.identity.di-hash-key는 공백이 아닌 32자 이상이어야 합니다.");
        }
        this.key = new SecretKeySpec(diHashKey.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    // 입력은 DI 하나뿐이다. 이메일·요청 ID·경로를 섞으면 같은 사람 비교가 깨진다
    public String hash(String di) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            byte[] result = mac.doFinal(di.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(result);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("DI 해시를 계산할 수 없습니다.", e);
        }
    }
}

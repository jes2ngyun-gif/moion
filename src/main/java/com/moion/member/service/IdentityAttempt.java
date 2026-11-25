package com.moion.member.service;

import com.moion.member.domain.AuthRoute;

import java.io.Serializable;
import java.time.Instant;

// 가입 전 세션에 묶인 본인인증 요청 한 건과 만료 판단
public record IdentityAttempt(String id, AuthRoute route, Instant expiresAt, Integer demoIdentityNo)
         implements Serializable {

    // 만료 시각 정각부터 사용할 수 없다
    public boolean isUsableAt(Instant now) {
        return now.isBefore(expiresAt);
    }
}

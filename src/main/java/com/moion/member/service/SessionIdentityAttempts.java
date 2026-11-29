package com.moion.member.service;

import jakarta.servlet.http.HttpSession;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

// 가입 전 세션의 현재 본인인증 요청을 관리한다
// 같은 세션의 발급·검사·소비는 모두 세션 잠금 객체 하나로 순서를 정한다(단일 서버·메모리 세션 전제)
@Component
public class SessionIdentityAttempts {

    static final String CURRENT_ATTEMPT = "moion.identity.currentAttempt";
    static final String DEMO_IDENTITY_NO = "moion.identity.demoIdentityNo";

    private final SecureRandom secureRandom = new SecureRandom();
    private final Clock clock;
    private final Duration ttl;

    public SessionIdentityAttempts(Clock clock,
                                   @Value("${moion.identity.attempt-ttl:10m}") Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    public Object mutexOf(HttpSession session) {
        return WebUtils.getSessionMutex(session);
    }

    // 새 요청을 발급하고 이전 미사용 요청을 교체한다
    public IdentityAttempt start(HttpSession session, IdentityVerificationProvider provider) {
        synchronized (mutexOf(session)) {
            Integer demoIdentityNo = (Integer) session.getAttribute(DEMO_IDENTITY_NO);
            if (demoIdentityNo == null) {
                demoIdentityNo = provider.assignDemoIdentityNo();
                if (demoIdentityNo != null) {
                    // 같은 세션에서 다시 인증해도 같은 시연 신원을 쓴다
                    session.setAttribute(DEMO_IDENTITY_NO, demoIdentityNo);
                }
            }
            IdentityAttempt attempt = new IdentityAttempt(newId(), provider.route(),
                    Instant.now(clock).plus(ttl), demoIdentityNo);
            session.setAttribute(CURRENT_ATTEMPT, attempt);
            return attempt;
        }
    }

    // 제출한 ID가 이 세션의 현재 요청이고 아직 유효하면 그 요청을, 아니면 null을 돌려준다
    public IdentityAttempt findUsable(HttpSession session, String identityVerificationId) {
        synchronized (mutexOf(session)) {
            IdentityAttempt current = (IdentityAttempt) session.getAttribute(CURRENT_ATTEMPT);
            if (current == null) {
                return null;
            }
            if (!current.id().equals(identityVerificationId)) {
                return null;
            }
            if (!current.isUsableAt(Instant.now(clock))) {
                return null;
            }
            return current;
        }
    }

    // 처음 확인한 요청이 아직 현재 요청이고 유효한지 다시 확인한다(외부 조회 뒤 저장 직전)
    public boolean isStillCurrent(HttpSession session, IdentityAttempt attempt) {
        synchronized (mutexOf(session)) {
            IdentityAttempt current = (IdentityAttempt) session.getAttribute(CURRENT_ATTEMPT);
            return attempt.equals(current) && current.isUsableAt(Instant.now(clock));
        }
    }

    // 회원 커밋 성공 뒤 그 요청만 소비한다. 그 사이 새 요청이 생겼다면 새 요청은 지우지 않는다
    public void consume(HttpSession session, IdentityAttempt attempt) {
        synchronized (mutexOf(session)) {
            IdentityAttempt current = (IdentityAttempt) session.getAttribute(CURRENT_ATTEMPT);
            if (attempt.equals(current)) {
                session.removeAttribute(CURRENT_ATTEMPT);
            }
        }
    }

    // 16바이트 난수를 소문자 16진수 32자로. KCP 조건(영문·숫자 40자 이하)을 만족한다
    private String newId() {
        byte[] bytes = new byte[16];
        secureRandom.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}

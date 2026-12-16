package com.moion.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.dto.LoginRequest;
import com.moion.member.support.StubIdentityProvider;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

// 서버를 띄우지 않고 MemberSessionService만 직접 호출하는 단위 테스트
// 인증 관리자를 람다로 바꿔 끼워 "언제, 어떤 결과로 끝나는지"를 테스트가 정한다. 세션은 MockHttpSession 하나를 함께 쓴다
class MemberSessionServiceTest {

    private final SessionIdentityAttempts attempts =
            new SessionIdentityAttempts(Clock.systemUTC(), Duration.ofMinutes(10));
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
    private final MockHttpSession session = new MockHttpSession();
    private final LoginRequest body = new LoginRequest("session@signup.test", "test-password-only");

    // 로그인 결과가 현재 스레드에 남아 다음 테스트로 넘어가지 않게 지운다
    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("로그인이 끝나면 가입용 두 속성이 사라지고 대기 중이던 본인인증 시작도 차단한다")
    void clearsAndPreventsLateStart() {
        // 로그인 전 세션에 가입 준비 정보 두 가지(시연 신원 번호, 진행 중인 본인인증)를 만들어 둔다
        session.setAttribute(SessionIdentityAttempts.DEMO_IDENTITY_NO, 1);
        var provider = new StubIdentityProvider();
        attempts.start(session, provider);
        // 회원 7번으로 로그인이 끝난다
        service(input -> verified("7")).login(body, request(), new MockHttpServletResponse());

        // 가입 준비 정보는 지워지고, 로그인된 세션에서는 본인인증을 새로 시작할 수 없다
        assertThat(session.getAttribute(SessionIdentityAttempts.CURRENT_ATTEMPT)).isNull();
        assertThat(session.getAttribute(SessionIdentityAttempts.DEMO_IDENTITY_NO)).isNull();
        assertThatThrownBy(() -> attempts.start(session, provider))
                .isInstanceOf(BusinessException.class).hasMessage("ACCESS_DENIED");
    }

    @Test
    @DisplayName("먼저 비밀번호 검사를 시작했어도 다른 로그인이 완료된 세션의 사용자를 덮어쓰지 않는다")
    void neverOverwritesAnotherLogin() throws Exception {
        // slow: 비밀번호 확인이 오래 걸리는 로그인(회원 7). fast: 바로 끝나는 로그인(회원 8). 둘은 같은 세션을 쓴다
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var slow = service(input -> {
            entered.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("대기 시간 초과");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
            return verified("7");
        });
        var fast = service(input -> verified("8"));
        // slow를 다른 스레드에서 먼저 시작한다. 확인 단계에서 멈춰 있는 동안 fast가 로그인을 끝낸다
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = pool.submit(() -> {
                try {
                    slow.login(body, request(), new MockHttpServletResponse());
                    throw new AssertionError("늦게 끝난 로그인도 성공함");
                } catch (BusinessException e) {
                    return e.getErrorCode();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(fast.login(new LoginRequest("other@signup.test", "another-password"),
                        request(), new MockHttpServletResponse())).isEqualTo(8L);
            } finally {
                // slow의 비밀번호 확인을 끝내 준다
                release.countDown();
            }
            // 늦게 끝난 slow는 거부되고, 세션에는 먼저 끝난 회원 8이 그대로 남는다
            assertThat(pending.get(10, TimeUnit.SECONDS)).isEqualTo(ErrorCode.ACCESS_DENIED);
        }
        var context = (SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(context.getAuthentication().getName()).isEqualTo("8");
    }

    @Test
    @DisplayName("인증 조회 장애는 500 계열 내부 오류로 처리하고 인증을 저장하지 않는다")
    void serviceFailureIsNotBadCredentials() {
        // 회원 조회 중 DB 장애 같은 내부 오류가 난 상황을 흉내 낸다
        var broken = service(input -> {
            throw new InternalAuthenticationServiceException("synthetic-error");
        });
        // 비밀번호 불일치(401)로 바꾸지 않고 내부 오류로 처리한다. 로그인 상태도 저장하지 않는다
        assertThatThrownBy(() -> broken.login(body, request(), new MockHttpServletResponse()))
                .isInstanceOf(BusinessException.class).hasMessage("INTERNAL_ERROR");
        assertThat(contexts.containsContext(request())).isFalse();
        // 요청 객체를 문자열로 바꿔도 이메일·비밀번호가 나오지 않는다(로그 유출 방지)
        assertThat(body.toString()).doesNotContain(body.email(), body.password());
    }

    // 같은 세션을 가진 새 요청
    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.setSession(session);
        return request;
    }

    // 인증 관리자만 바꿔 끼운 서비스
    private MemberSessionService service(AuthenticationManager manager) {
        return new MemberSessionService(manager, new PasswordPolicy(), attempts, contexts,
                new HttpSessionCsrfTokenRepository(), new SecurityContextLogoutHandler());
    }

    // 확인이 끝난 인증 결과. 이름은 회원 번호 문자열
    private UsernamePasswordAuthenticationToken verified(String id) {
        return UsernamePasswordAuthenticationToken.authenticated(id, null, List.of());
    }
}

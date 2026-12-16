package com.moion.member.service;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.dto.LoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.util.WebUtils;

// 로그인·로그아웃의 세션 처리
// 이메일·비밀번호 확인은 AuthenticationManager에 맡기고, 확인이 끝난 뒤 세션을 바꾸는 일은 세션 잠금 안에서 한다
@Service
public class MemberSessionService {

    private static final Logger log = LoggerFactory.getLogger(MemberSessionService.class);

    private final AuthenticationManager manager;
    private final PasswordPolicy passwords;
    private final SessionIdentityAttempts attempts;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository tokens;
    private final LogoutHandler logoutHandler;

    public MemberSessionService(AuthenticationManager manager, PasswordPolicy passwords,
                                SessionIdentityAttempts attempts, HttpSessionSecurityContextRepository contexts,
                                HttpSessionCsrfTokenRepository tokens, LogoutHandler logoutHandler) {
        this.manager = manager;
        this.passwords = passwords;
        this.attempts = attempts;
        this.contexts = contexts;
        this.tokens = tokens;
        this.logoutHandler = logoutHandler;
    }

    // 로그인. 성공하면 회원 번호를 돌려준다
    public Long login(LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        // CSRF 토큰을 받을 때 만들어진 세션이 있어야 한다. 여기서 새 세션을 만들지 않는다
        HttpSession session = requireSession(request);
        // 잠금 객체만 미리 꺼내 둔다. 비밀번호 비교(BCrypt)는 오래 걸리므로 잠금 밖에서 한다
        Object mutex = sessionMutex(session);
        // 다른 요청이 먼저 로그인할 수 있으므로 비밀번호 비교 뒤 잠금 안에서 재검사한다.
        Authentication verified = authenticate(body);
        // 인증 결과의 이름은 회원 번호 문자열이다(MemberDetailsService에서 그렇게 만든다)
        Long memberId = Long.valueOf(verified.getName());

        synchronized (mutex) {
            // 비밀번호를 확인하는 사이 세션이 사라졌거나 바뀌었으면 중단한다
            if (request.getSession(false) != session) {
                throw new BusinessException(ErrorCode.AUTH_REQUIRED);
            }
            // 같은 브라우저의 다른 요청이 먼저 로그인을 끝냈다면 그 로그인을 덮어쓰지 않는다
            if (contexts.containsContext(request)) {
                throw new BusinessException(ErrorCode.ACCESS_DENIED);
            }
            // 세션 고정 공격 방어: 로그인 전부터 쓰던 세션 ID를 새 값으로 바꾼다. 세션 안의 속성은 그대로 따라온다
            request.changeSessionId();
            // 그래서 가입 준비 정보와 로그인 전 CSRF 토큰은 직접 지운다. 새 토큰은 로그인 뒤 다시 받아야 한다
            attempts.clearForLogin(session);
            tokens.saveToken(null, request, response);
            // 새 컨텍스트에 인증 결과를 담아 세션에 저장한다. 이 저장이 있어야 다음 요청에서도 로그인 상태다
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(verified);
            contexts.saveContext(context, request, response);
            // 지금 처리 중인 요청에도 같은 인증 결과를 알려 둔다
            SecurityContextHolder.setContext(context);
        }
        return memberId;
    }

    // 로그아웃. 요청을 보낸 브라우저의 세션 하나만 끝낸다
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = requireSession(request);
        synchronized (sessionMutex(session)) {
            // 필터를 통과한 뒤 다른 요청이 먼저 로그아웃했을 수 있어 잠금 안에서 다시 확인한다
            if (!contexts.containsContext(request)) {
                throw new BusinessException(ErrorCode.AUTH_REQUIRED);
            }
            // 세션 무효화 → 인증 정보 비우기 → JSESSIONID 쿠키 만료(SecurityConfig의 sessionLogout)
            logoutHandler.logout(request, response, SecurityContextHolder.getContext().getAuthentication());
        }
    }

    // 이메일·비밀번호 확인. 실패 원인에 따라 401과 500을 나눈다
    private Authentication authenticate(LoginRequest body) {
        String password = passwords.normalizeForLogin(body.password());
        // "아직 확인되지 않은" 입력을 만들어 넘긴다. 확인이 끝난 인증 결과는 AuthenticationManager만 만든다
        var input = UsernamePasswordAuthenticationToken.unauthenticated(body.email(), password);
        try {
            return manager.authenticate(input);
            // 비밀번호 불일치·없는 회원·사용할 수 없는 계정은 같은 응답으로 묶는다
        } catch (BadCredentialsException | UsernameNotFoundException | AccountStatusException e) {
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        } catch (AuthenticationException | IllegalArgumentException e) {
            // 조회 장애·해시 설정 오류를 비밀번호 불일치로 돌리지 않는다. 원문은 기록하지 않는다.
            log.error("로그인 처리 오류 유형 {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
            // 성공·실패와 관계없이 입력 객체에 남은 비밀번호를 지운다
        } finally {
            input.eraseCredentials();
        }
    }

    // 세션마다 하나씩 등록된 잠금 객체(세션이 만들어질 때 HttpSessionMutexListener가 넣는다)
    private Object sessionMutex(HttpSession session) {
        try {
            return WebUtils.getSessionMutex(session);
        } catch (IllegalStateException expired) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
    }

    // getSession(false): 세션이 없으면 새로 만들지 않고 null을 준다
    private HttpSession requireSession(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        return session;
    }
}

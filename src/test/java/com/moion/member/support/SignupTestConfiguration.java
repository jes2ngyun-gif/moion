package com.moion.member.support;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

// 가입 API 테스트 공통 설정: 이동 가능한 Clock, 조작 가능한 인증 조회기, 로그인 여부 확인용 테스트 경로
@TestConfiguration(proxyBeanMethods = false)
public class SignupTestConfiguration {

    @Bean
    @Primary
    public com.moion.member.supprot.MutableClock testClock() {
        return new com.moion.member.supprot.MutableClock(Instant.parse("2026-11-28T00:00:00Z"), ZoneId.of("Asia/Seoul"));
    }

    @Bean
    @Primary
    public StubIdentityProvider stubIdentityProvider() {
        StubIdentityProvider stub = new StubIdentityProvider();
        stub.reset();
        return stub;
    }

    // 테스트 전용 경로 /test/** 만 맡는 보안 설정. 세션의 로그인 정보는 운영 설정과 같은 방식으로 읽는다
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public SecurityFilterChain authStatusFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/test/**")
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
        return http.build();
    }

    // 같은 세션의 요청자가 익명인지 알려 주는 테스트 전용 경로. 함수형 라우트라 다른 테스트 컨텍스트에는 등록되지 않는다
    @Bean
    public RouterFunction<ServerResponse> authStatusRoute() {
        return RouterFunctions.route()
                .GET("/test/auth-status", request -> {
                    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
                    boolean anonymous = authentication == null
                            || authentication instanceof AnonymousAuthenticationToken;
                    return ServerResponse.ok().body(Map.of("anonymous", anonymous));
                })
                .build();
    }

    // 로그인 여부를 실제 보안 규칙 그대로 확인하려고 /api/** 아래에 둔 조회 경로
    // /test/** 와 달리 따로 허용하는 규칙이 없다. 로그인 없이 부르면 401, 로그인하면 회원 번호를 준다
    // 운영 API 체인을 통과하는 테스트 전용 경로. 자격 증명이나 세션 식별자를 반환하지 않는다
    @Bean
    public RouterFunction<ServerResponse> protectedSessionRoute() {
        return RouterFunctions.route()
                .GET("/api/_test/session", request -> {
                    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                    // minimal: 세션의 인증 정보에 회원 번호 문자열만 있고 비밀번호·부가 정보·매장 권한이 없는지
                    // FACTOR_PASSWORD는 Spring Security가 "비밀번호로 인증했다"는 뜻으로 붙이는 표시다
                    boolean minimal = auth.getPrincipal() instanceof String && auth.getCredentials() == null
                            && auth.getDetails() == null && auth.getAuthorities().stream()
                            .allMatch(item -> "FACTOR_PASSWORD".equals(item.getAuthority()));
                    return ServerResponse.ok().body(Map.of(
                            "memberId", Long.valueOf(auth.getName()), "minimal", minimal));
                })
                .build();
    }
}

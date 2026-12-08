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
}
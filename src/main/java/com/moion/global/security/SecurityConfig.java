package com.moion.global.security;

import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.util.HttpSessionMutexListener;


@Configuration
public class SecurityConfig {

    // API 문서의 헤더 이름. 세션 저장소의 기본값(X-CSRF-TOKEN)과 달라서 직접 지정한다
    public static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   CsrfAccessDeniedHandler csrfAccessDeniedHandler) throws Exception {
        HttpSessionCsrfTokenRepository csrfTokenRepository = new HttpSessionCsrfTokenRepository();
        csrfTokenRepository.setHeaderName(CSRF_HEADER_NAME);

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
                // 기본 로그인·로그아웃 경로가 저절로 열리지 않게 끈다
                .formLogin(formLogin -> formLogin.disable())
                .httpBasic(httpBasic -> httpBasic.disable())
                .logout(logout -> logout.disable())
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/identity-verifications", "/api/members").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exception -> exception.accessDeniedHandler(csrfAccessDeniedHandler));
        return http.build();

    }

    // 비밀번호 해시: Spring  기본 팩토리. 새 값은 {bcrypt}로 저장, 앞의 식별자로 방식을 구분
    // BCrypt는 72바이트까지 처리하므로 가입 입력은 PasswordPolicy에서 72바이트 이하로 제한한다
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    // 세션이 만들어질 때 세션마다 잠금 객체를 하나 등록(WebUtils.getSessionMutex로 꺼낸다)
    @Bean
    public ServletListenerRegistrationBean<HttpSessionMutexListener> sessionMutexListener() {
        return new ServletListenerRegistrationBean<>(new HttpSessionMutexListener());
    }
}

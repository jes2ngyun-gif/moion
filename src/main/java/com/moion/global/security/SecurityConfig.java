package com.moion.global.security;

import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.util.HttpSessionMutexListener;

import java.util.HashMap;
import java.util.Map;

// 세션 CSRF 저장소와 헤더 이름, 헤더 전용 처리기, 허용 경로, 기본 로그인·로그아웃 끄기, 비밀번호 인코더, 세션 잠금 객체 등록.
@Configuration
public class SecurityConfig {

    // API 문서의 헤더 이름. 세션 저장소의 기본값(X-CSRF-TOKEN)과 달라서 직접 지정한다
    public static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    private static final String PASSWORD_ENCODER_ID = "pbkdf2@SpringSecurity_v5_8";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   com.moion.global.security.CsrfAccessDeniedHandler csrfAccessDeniedHandler) throws Exception {
        HttpSessionCsrfTokenRepository csrfTokenRepository = new HttpSessionCsrfTokenRepository();
        csrfTokenRepository.setHeaderName(CSRF_HEADER_NAME);

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
                // 로그인 API는 다음 PR에서 만든다. 기본 로그인·로그아웃 경로가 저절로 열리지 않게 끈다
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

    // 비밀번호 해시: 앞에 {pbkdf2@SpringSecurity_v5_8} 식별자가 붙어 나중에 방식을 바꿔도 구분된다
    @Bean
    public PasswordEncoder passwordEncoder() {
        Map<String, PasswordEncoder> encoders = new HashMap<>();
        encoders.put(PASSWORD_ENCODER_ID, Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8());
        return new DelegatingPasswordEncoder(PASSWORD_ENCODER_ID, encoders);
    }

    // 세션이 만들어질 때 세션마다 잠금 객체를 하나 등록한다(WebUtils.getSessionMutex로 꺼낸다)
    @Bean
    public ServletListenerRegistrationBean<HttpSessionMutexListener> sessionMutexListener() {
        return new ServletListenerRegistrationBean<>(new HttpSessionMutexListener());
    }
}

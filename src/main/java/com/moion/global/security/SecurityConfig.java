package com.moion.global.security;

import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.util.HttpSessionMutexListener;

@Configuration
public class SecurityConfig {

    // API 문서의 헤더 이름. 세션 저장소의 기본값(X-CSRF-TOKEN)과 달라서 직접 지정한다
    public static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    // CSRF 토큰을 세션에 보관하는 저장소. 필터와 로그인 서비스가 같은 객체를 써야 해서 빈으로 등록한다
    // (로그인에 성공하면 서비스가 이 저장소에서 로그인 전 토큰을 지운다)
    @Bean
    public HttpSessionCsrfTokenRepository csrfTokens() {
        var tokens = new HttpSessionCsrfTokenRepository();
        tokens.setHeaderName(CSRF_HEADER_NAME);
        return tokens;
    }

    // 로그인 결과(SecurityContext)를 세션에 저장하고 다음 요청에서 다시 읽는 저장소
    // 주소 뒤에 ;jsessionid=... 를 붙이는 방식은 세션 ID가 주소로 새어 나가므로 끈다
    @Bean
    public HttpSessionSecurityContextRepository sessionContexts() {
        var contexts = new HttpSessionSecurityContextRepository();
        contexts.setDisableUrlRewriting(true);
        return contexts;
    }

    // 이메일·비밀번호 확인 담당. 회원 조회(UserDetailsService)와 해시 비교(PasswordEncoder)를 묶는다
    // setForcePrincipalAsString(true): 인증 결과에 UserDetails 객체 대신 이름(회원 번호 문자열)만 남긴다
    // 세션에는 이 인증 결과가 저장되므로 비밀번호 해시가 세션에 들어가지 않는다
    @Bean
    public AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        provider.setForcePrincipalAsString(true);
        return new ProviderManager(provider);
    }

    // 로그아웃 때 할 일 두 가지를 순서대로 묶는다
    // 1) 서버 세션을 무효화하고 인증 정보를 비운다  2) 브라우저의 JSESSIONID 쿠키를 만료시킨다
    @Bean
    public LogoutHandler sessionLogout(HttpSessionSecurityContextRepository contexts) {
        var clear = new SecurityContextLogoutHandler();
        clear.setSecurityContextRepository(contexts);
        return new CompositeLogoutHandler(clear, new CookieClearingLogoutHandler("JSESSIONID"));
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ApiSecurityErrorHandler errors,
                                                   HttpSessionCsrfTokenRepository tokens,
                                                   HttpSessionSecurityContextRepository contexts) throws Exception {
        http
                // CSRF: 세션에 저장한 토큰과 요청 헤더 X-XSRF-TOKEN만 비교한다(요청 파라미터 _csrf는 받지 않는다)
                .csrf(csrf -> csrf
                        .csrfTokenRepository(tokens)
                        .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
                // 인증 결과는 서비스가 저장소에 직접 저장할 때만 세션에 남는다(자동 저장 없음)
                .securityContext(context -> context
                        .securityContextRepository(contexts)
                        .requireExplicitSave(true))
                // 요청 캐시는 로그인 뒤 원래 가려던 주소로 돌려보내는 기능이다. JSON API에는 필요 없어 끈다
                .requestCache(cache -> cache.disable())
                // 기본 로그인 화면·Basic 인증·기본 /logout 처리를 끈다. 로그인과 로그아웃은 컨트롤러가 직접 맡는다
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                // 경로별 규칙. 위에서부터 먼저 맞는 규칙 하나가 적용된다
                .authorizeHttpRequests(authorize -> authorize
                        // 토큰 받기는 로그인 여부와 관계없이 연다
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        // 로그인·본인인증 시작·가입은 로그인하지 않은 브라우저 전용. 로그인한 채로 호출하면 403 ACCESS_DENIED
                        .requestMatchers(HttpMethod.POST, "/api/auth/login",
                                "/api/identity-verifications", "/api/members").anonymous()
                        // 로그아웃은 로그인한 브라우저만
                        .requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
                        // 위 POST 규칙에 걸리지 않은 나머지 메서드(GET 등)는 모두 막는다. GET으로는 로그아웃되지 않는다
                        .requestMatchers("/api/auth/login", "/api/auth/logout").denyAll()
                        // 나머지 API는 로그인 필요. 로그인 없이 오면 401 AUTH_REQUIRED
                        .requestMatchers("/api/**").authenticated()
                        // API가 아닌 경로는 로그인해도 열지 않는다
                        .anyRequest().denyAll())
                // 필터 단계에서 거부된 요청의 응답은 ApiSecurityErrorHandler가 쓴다
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors));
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

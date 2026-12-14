package com.moion.global.demo;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

// demo 프로필이 켜져 있고 prod 프로필은 꺼져 있을 때만 /demo/** 를 맡는 보안 설정. 기본 설정보다 먼저 적용된다
// 시연 화면 파일을 읽는 GET만 열고 나머지 메서드는 막는다. /demo/** 밖의 경로는 기본 설정이 그대로 맡는다
// @Profile({"demo", "!prod"})는 둘 중 하나만 맞아도 등록되므로 쓰지 않는다. 두 조건을 한 식으로 묶는다
@Configuration
@Profile("demo & !prod")
public class DemoSecurityConfig {

    @Bean
    @Order(0)
    public SecurityFilterChain demoStaticFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/demo/**")
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET).permitAll()
                        .anyRequest().denyAll());
        return http.build();
    }
}

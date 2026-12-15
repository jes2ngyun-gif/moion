package com.moion.global.demo;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

// demo 프로필이 켜져 있고 prod 프로필은 꺼져 있을 때만 시연 화면(/demo/**)을 classpath:/demo-static/에서 내려준다
@Configuration
@Profile("demo & !prod")
public class DemoStaticResourceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/demo/**")
                .addResourceLocations("classpath:/demo-static/");
    }
}

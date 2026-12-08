package com.moion.global.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;

import java.util.function.Supplier;

// CSRF 토큰은 지정 헤더(X-XSRF-TOKEN)로만 받는다
// 기본 처리기는 헤더가 없으면 요청 파라미터(_csrf)도 읽으므로, 헤더가 없거나 비어 있으면 바로 토큰 없음으로 본다
// 토큰 발급(마스킹)과 헤더 값 검증은 기본 XOR 처리기에 맡긴다
public class HeaderOnlyCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final XorCsrfTokenRequestAttributeHandler delegate = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
        delegate.handle(request, response, csrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        String headerValue = request.getHeader(csrfToken.getHeaderName());
        if (headerValue == null || headerValue.isBlank()) {
            return null;
        }
        return delegate.resolveCsrfTokenValue(request, csrfToken);
    }
}

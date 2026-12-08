package com.moion.global.security;

import com.moion.global.api.ApiResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// API 1-0. CSRF 토큰과 헤더 이름을 no-store로 내려준다.
@RestController
public class CsrfController {

    // 이 값은 요청마다 다르게 인코딩되지만 같은 세션의 토큰이라 어느 값을 보내도 검증을 통과한다
    @GetMapping("/api/auth/csrf")
    public ResponseEntity<ApiResponse<CsrfResponse>> csrf(CsrfToken csrfToken) {
        CsrfResponse data = new CsrfResponse(csrfToken.getHeaderName(), csrfToken.getToken());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("보안 토큰을 발급했습니다.", data));
    }

    public record CsrfResponse(String headerName, String token) {

    }
}

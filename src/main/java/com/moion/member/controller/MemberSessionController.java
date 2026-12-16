package com.moion.member.controller;

import com.moion.global.api.ApiResponse;
import com.moion.member.dto.LoginRequest;
import com.moion.member.service.MemberSessionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

// 로그인·로그아웃 API. 요청 검증과 응답 변환만 맡고 세션 처리는 MemberSessionService에 넘긴다
@RestController
public class MemberSessionController {

    private final MemberSessionService sessions;

    public MemberSessionController(MemberSessionService sessions) {
        this.sessions = sessions;
    }

    // @Valid 검증에 실패하면 서비스까지 가지 않고 400 INVALID_INPUT이 된다
    // no-store: 로그인 결과 응답을 브라우저나 중간 서버가 저장해 두지 않게 한다
    @PostMapping("/api/auth/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@Valid @RequestBody LoginRequest body,
                                                            HttpServletRequest request,
                                                            HttpServletResponse response) {
        Long memberId = sessions.login(body, request, response);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("로그인했습니다.", new LoginResponse(memberId)));
    }

    // 본문도 회원 번호도 받지 않는다. 대상은 요청을 보낸 브라우저의 현재 세션이다
    @PostMapping("/api/auth/logout")
    public ResponseEntity<ApiResponse<LogoutResponse>> logout(HttpServletRequest request,
                                                              HttpServletResponse response) {
        sessions.logout(request, response);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("로그아웃했습니다.", new LogoutResponse(true)));
    }

    // 응답 data에 들어가는 값. 이메일 같은 다른 회원 정보는 넣지 않는다
    public record LoginResponse(Long memberId) {
    }

    public record LogoutResponse(boolean loggedOut) {
    }
}

package com.moion.member.controller;

import com.moion.global.api.ApiResponse;
import com.moion.member.dto.SignupRequest;
import com.moion.member.dto.SignupResponse;
import com.moion.member.service.MemberSignupFacade;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

// API 회원가입. 입력 검증(@Valid) 뒤 파사드에 맡긴다. 비밀번호 규칙은 PasswordPolicy 한 곳 에만 있다
@RestController
public class MemberController {

    private final MemberSignupFacade memberSignupFacade;

    public MemberController(MemberSignupFacade memberSignupFacade) {
        this.memberSignupFacade = memberSignupFacade;
    }

    // 가입 뒤에도 로그인 상태가 아니다
    @PostMapping("/api/members")
    public ResponseEntity<ApiResponse<SignupResponse>> signup(@Valid @RequestBody SignupRequest body,
                                                              HttpServletRequest request) {
        Long memberId = memberSignupFacade.signup(request.getSession(), body);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("회원가입이 완료됐습니다.", new SignupResponse(memberId, true)));
    }
}

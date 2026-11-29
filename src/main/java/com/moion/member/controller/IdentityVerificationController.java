package com.moion.member.controller;

import com.moion.global.api.ApiResponse;
import com.moion.member.dto.IdentityVerificationStartResponse;
import com.moion.member.service.MemberSignupFacade;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

// 본인인증 시작
@RestController
public class IdentityVerificationController {

    private final MemberSignupFacade memberSignupFacade;

    public IdentityVerificationController(MemberSignupFacade memberSignupFacade) {
        this.memberSignupFacade = memberSignupFacade;
    }

    // 채널·어뎁터는 서버 설정으로 정한다
    @PostMapping("/api/identity-verifications")
    public ResponseEntity<ApiResponse<IdentityVerificationStartResponse>> start(HttpServletRequest request) {
        IdentityVerificationStartResponse data = memberSignupFacade.start(request.getSession());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("본인인증을 시작했습니다.", data));
    }
}

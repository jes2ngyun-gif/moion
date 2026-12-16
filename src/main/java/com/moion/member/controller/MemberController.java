package com.moion.member.controller;

import com.moion.global.api.ApiResponse;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.dto.MyInfoResponse;
import com.moion.member.dto.SignupRequest;
import com.moion.member.dto.SignupResponse;
import com.moion.member.service.MemberSignupFacade;
import com.moion.member.service.MyInfoService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MemberController {

    private final MemberSignupFacade memberSignupFacade;
    private final MyInfoService myInfoService;

    public MemberController(MemberSignupFacade memberSignupFacade, MyInfoService myInfoService) {
        this.memberSignupFacade = memberSignupFacade;
        this.myInfoService = myInfoService;
    }

    // 가입 뒤에도 로그인 상태가 아니다
    @PostMapping("/api/members")
    public ResponseEntity<ApiResponse<SignupResponse>> signup(@Valid @RequestBody SignupRequest body,
                                                              HttpServletRequest request) {
        Long memberId = memberSignupFacade.signup(request.getSession(), body);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("회원가입이 완료됐습니다.", new SignupResponse(memberId, true)));
    }

    // 로그인 때 세션에 저장한 principal만 사용한다. 요청자가 조회 대상을 지정할 수 없다.
    @GetMapping("/api/members/me")
    public ResponseEntity<ApiResponse<MyInfoResponse>> me(@AuthenticationPrincipal String principal) {
        MyInfoResponse data = myInfoService.getMyInfo(currentMemberId(principal));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("내 정보를 조회했습니다.", data));
    }

    // 로그인 때 저장한 회원 번호 문자열을 양의 Long으로 복원한다.
    private long currentMemberId(String principal) {
        if (principal == null || !principal.matches("[1-9][0-9]{0,18}")) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        try {
            return Long.parseLong(principal);
        } catch (NumberFormatException overflow) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
    }
}

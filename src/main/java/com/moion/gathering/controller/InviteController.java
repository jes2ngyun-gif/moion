package com.moion.gathering.controller;

import com.moion.gathering.dto.InvitePreviewResponse;
import com.moion.gathering.service.InvitePreviewService;
import com.moion.global.api.ApiResponse;
import com.moion.global.security.CurrentMemberId;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

// 초대 링크 API. 토큰은 주소로만 받고 응답과 로그에 남기지 않는다
@RestController
public class InviteController {

    private final InvitePreviewService invitePreviewService;

    public InviteController(InvitePreviewService invitePreviewService) {
        this.invitePreviewService = invitePreviewService;
    }

    // 로그인한 회원이면 참여하기 전에도 볼 수 있다. 조회만 하므로 CSRF 헤더가 필요 없다
    @GetMapping("/api/invites/{token}")
    public ResponseEntity<ApiResponse<InvitePreviewResponse>> preview(
            @AuthenticationPrincipal String principal,
            @PathVariable String token) {
        InvitePreviewResponse data = invitePreviewService.preview(CurrentMemberId.parse(principal), token);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("초대 링크를 확인했습니다.", data));
    }
}

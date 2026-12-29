package com.moion.gathering.controller;

import com.moion.gathering.dto.FinalCheckResponse;
import com.moion.global.api.ApiResponse;
import com.moion.global.security.CurrentMemberId;
import com.moion.gathering.service.FinalCheckService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

// 매장에 요청하기 전에 각자 낼 금액과 환불 기준을 보는 화면
@RestController
public class FinalCheckController {

    private final FinalCheckService finalCheckService;

    public FinalCheckController(FinalCheckService finalCheckService) {
        this.finalCheckService = finalCheckService;
    }

    // 조회만 한다. 화면을 열었다고 금액을 확인한 것으로 저장하지 않는다.
    @GetMapping("/api/gatherings/{gatheringId}/final-check")
    public ResponseEntity<ApiResponse<FinalCheckResponse>> finalCheck(
            @AuthenticationPrincipal String principal,
            @PathVariable String gatheringId) {
        long memberId = CurrentMemberId.parse(principal);
        FinalCheckResponse data = finalCheckService.getFinalCheck(memberId, PathId.gathering(gatheringId));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("최종 확인 내용을 조회했습니다.", data));

    }
}

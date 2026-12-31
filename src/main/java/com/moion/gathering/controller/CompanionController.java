package com.moion.gathering.controller;

import com.moion.gathering.dto.CompanionRequest;
import com.moion.gathering.dto.CompanionResponse;
import com.moion.gathering.service.CompanionService;
import com.moion.global.api.ApiResponse;
import com.moion.global.security.CurrentMemberId;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

// 내가 데려올 동반인을 등록한다. 가족 8명을 한 명이 예약하면 나머지 7명이 동반인이다
@RestController
public class CompanionController {

    private final CompanionService companionService;

    public CompanionController(CompanionService companionService) {
        this.companionService = companionService;
    }

    // 주소의 me는 세션의 회원이다. 다른 사람의 동반인은 바꿀 수 없다
    // 한 명씩 더하지 않고 전체를 바꾼다. 빈 목록을 보내면 모두 빠진다
    @PutMapping("/api/gatherings/{gatheringId}/participants/me/companions")
    public ResponseEntity<ApiResponse<CompanionResponse>> replaceMine(
            @AuthenticationPrincipal String principal,
            @PathVariable String gatheringId,
            @RequestBody JsonNode body) {
        long memberId = CurrentMemberId.parse(principal);
        long gathering = PathId.gathering(gatheringId);
        CompanionResponse data = companionService.replaceMine(memberId, gathering, CompanionRequest.from(body));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("동반인 구성을 저장했습니다.", data));
    }
}

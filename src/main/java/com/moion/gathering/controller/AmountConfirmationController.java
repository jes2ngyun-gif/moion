package com.moion.gathering.controller;

import com.moion.gathering.dto.AmountConfirmationRequest;
import com.moion.gathering.dto.AmountConfirmationResponse;
import com.moion.gathering.service.AmountConfirmationService;
import com.moion.gathering.service.AmountConfirmationService.ConfirmationResult;
import com.moion.global.api.ApiResponse;
import com.moion.global.security.CurrentMemberId;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

// 최종 확인 화면에서 본인이 낼 금액을 확인한다
@RestController
public class AmountConfirmationController {

    private final AmountConfirmationService amountConfirmationService;

    public AmountConfirmationController(AmountConfirmationService amountConfirmationService) {
        this.amountConfirmationService = amountConfirmationService;
    }

    // 확인하는 사람은 세션의 회원이다. 다른 사람 대신 확인할 수 없다
    // 새로 저장하면 201, 이미 유효한 확인이 있으면 200이다
    @PostMapping("/api/gatherings/{gatheringId}/confirmations")
    public ResponseEntity<ApiResponse<AmountConfirmationResponse>> confirm(
            @AuthenticationPrincipal String principal,
            @PathVariable String gatheringId,
            @RequestBody JsonNode body) {
        long memberId = CurrentMemberId.parse(principal);
        long gathering = PathId.gathering(gatheringId);
        ConfirmationResult result = amountConfirmationService.confirm(
                memberId, gathering, AmountConfirmationRequest.from(body));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(result.created() ? "금액을 확인했습니다." : "이미 확인한 금액입니다.",
                        result.data()));
    }
}

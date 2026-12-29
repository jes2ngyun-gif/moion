package com.moion.gathering.controller;

import com.moion.gathering.dto.CartItemQuantityRequest;
import com.moion.gathering.dto.CartItemQuantityResponse;
import com.moion.gathering.dto.CartItemRemovalResponse;
import com.moion.gathering.dto.DraftRevisionQuery;
import com.moion.gathering.service.CartItemService;
import com.moion.global.api.ApiResponse;
import com.moion.global.security.CurrentMemberId;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

// 공동 장바구니 편집 API
@RestController
public class CartItemController {

    private final CartItemService cartItemService;

    public CartItemController(CartItemService cartItemService) {
        this.cartItemService = cartItemService;
    }

    // 더하기가 아니라 최종 수량을 지정한다. 새로 담거나 수량을 바꾸거나 모두 200이다
    @PutMapping("/api/gatherings/{gatheringId}/cart-items/{menuId}")
    public ResponseEntity<ApiResponse<CartItemQuantityResponse>> changeQuantity(
            @AuthenticationPrincipal String principal,
            @PathVariable String gatheringId,
            @PathVariable String menuId,
            @RequestBody JsonNode body) {
        long memberId = CurrentMemberId.parse(principal);
        long gathering = PathId.gathering(gatheringId);
        long menu = PathId.menu(menuId);
        CartItemQuantityRequest request = CartItemQuantityRequest.from(body);
        CartItemQuantityResponse data = cartItemService.changeQuantity(
                memberId, gathering, menu, request.quantity(), request.draftRevision());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("장바구니 수량을 저장했습니다.", data));
    }

    // 메뉴 한 종류를 모두 뺀다. 버전은 주소의 ? 뒤에서만 읽고 본문은 보지 않는다
    @DeleteMapping("/api/gatherings/{gatheringId}/cart-items/{menuId}")
    public ResponseEntity<ApiResponse<CartItemRemovalResponse>> removeItem(
            @AuthenticationPrincipal String principal,
            @PathVariable String gatheringId,
            @PathVariable String menuId,
            HttpServletRequest request) {
        long memberId = CurrentMemberId.parse(principal);
        long gathering = PathId.gathering(gatheringId);
        long menu = PathId.menu(menuId);
        int draftRevision = DraftRevisionQuery.parse(request.getQueryString());
        CartItemRemovalResponse data = cartItemService.removeItem(memberId, gathering, menu, draftRevision);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("장바구니에서 메뉴를 뺐습니다.", data));
    }

}

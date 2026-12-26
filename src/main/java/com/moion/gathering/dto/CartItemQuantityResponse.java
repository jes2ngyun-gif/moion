package com.moion.gathering.dto;

// 저장된 최종 수량과 현재 단가. totalAmount는 이 메뉴만이 아니라 공동 장바구니 전체 합계다
public record CartItemQuantityResponse(
        long gatheringId,
        long menuId,
        int quantity,
        long unitPrice,
        long totalAmount,
        int draftRevision
) {
}

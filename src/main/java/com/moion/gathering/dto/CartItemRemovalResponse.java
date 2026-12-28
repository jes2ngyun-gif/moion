package com.moion.gathering.dto;

// 뺀 메뉴 번호와 남은 장바구니의 합계. 마지막 메뉴를 빼면 totalAmount는 0이다
public record CartItemRemovalResponse(
        long gatheringId,
        long removedMenuId,
        long totalAmount,
        int draftRevision
) {
}

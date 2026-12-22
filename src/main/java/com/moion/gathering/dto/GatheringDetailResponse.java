package com.moion.gathering.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

// 모임 상세. 편집 중에는 menus·cartItems가, 확정 뒤에는 orderSheet가 채워진다
// blockedMembers는 편집 중인 예약자에게만 있다. null이면 응답에 키 자체가 없다
public record GatheringDetailResponse(
        long gatheringId,
        String gatheringStatus,
        int draftRevision,
        long timeSlotId,
        int visitorCount,
        int payerCount,
        List<MenuItem> menus,
        List<CartItem> cartItems,
        OrderSheet orderSheet,
        InviteLinkResponse inviteLink,
        Long storeRequestId,
        Long reservationId,
        int lastInviteVersion,
        OffsetDateTime myJoinedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<BlockedMember> blockedMembers
) {

    // 지금 담을 수 있는 메뉴와 현재 가격
    public record MenuItem(long menuId, String name, long unitPrice) {
    }

    public record CartItem(long menuId, int quantity) {
    }

    // 확정 당시의 품목과 금액. 이후 메뉴 가격이 바뀌어도 그대로다
    public record OrderSheet(long orderSheetId, int version, List<OrderItem> items, long totalAmount) {
    }

    public record OrderItem(long menuId, String name, long unitPrice, int quantity, long lineAmount) {
    }

    public record BlockedMember(long memberId, long blockId, String displayName) {
    }

    // 차단된 회원의 이름과 초대 주소가 로그에 찍히지 않게 한다
    @Override
    public String toString() {
        return "GatheringDetailResponse[gatheringId=" + gatheringId + "]";
    }
}

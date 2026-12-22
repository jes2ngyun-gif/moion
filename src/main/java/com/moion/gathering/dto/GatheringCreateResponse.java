package com.moion.gathering.dto;

// 모임 생성 결과. 예약자 본인이 참여 1건과 최초 링크 1개가 함께 저장된 상태
public record GatheringCreateResponse(long gatheringId,
                                      long hostMemberId,
                                      long timeSlotId,
                                      String gatheringStatus,
                                      int draftRevision,
                                      InviteLinkResponse inviteLink) {
}

package com.moion.gathering.dto;

// 참여 결과. visitorCount는 동반인까지 포함한 현재 방문 인원, draftRevision은 분담안(주문 내용) 버전이다
public record InviteJoinResponse(
        long gatheringId,
        long memberId,
        String participantStatus,
        int visitorCount,
        int draftRevision) {
}

package com.moion.gathering.dto;

// companionCount는 내 동반인, myShareUnits는 본인을 포함한 내 몫, visitorCount는 모임 전체 방문 인원이다
public record CompanionResponse(long gatheringId, long memberId, int companionCount, int myShareUnits,
                                int visitorCount, int draftRevision) {
}

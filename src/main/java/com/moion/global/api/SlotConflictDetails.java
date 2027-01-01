package com.moion.global.api;

// 같은 회차에서 본인이 이미 참여 중인 모임. 다른 사람의 모임 ID는 담지 않는다.
public record SlotConflictDetails(long conflictingGatheringId) implements ErrorDetails {
}

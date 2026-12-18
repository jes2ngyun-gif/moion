package com.moion.global.api;

// 본인이 같은 회차의 진행 중 모임에 이미 속해 있을 때. 확인된 모임 ID 하나만 싣는다
public class DuplicateSlotParticipationException extends RuntimeException {

    private final long conflictingGatheringId;

    public DuplicateSlotParticipationException(long conflictingGatheringId) {
        super(ErrorCode.DUPLICATE_SLOT_PARTICIPATION.name());
        if (conflictingGatheringId <= 0) {
            throw new IllegalArgumentException("충돌 모임 ID는 양수여야 한다");
        }
        this.conflictingGatheringId = conflictingGatheringId;
    }

    public long getConflictingGatheringId() {
        return conflictingGatheringId;
    }
}

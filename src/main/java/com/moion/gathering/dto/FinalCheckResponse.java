package com.moion.gathering.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moion.gathering.domain.ShareExclusion;

import java.time.OffsetDateTime;
import java.util.List;

// 최종 확인 화면. 금액과 동반인 수는 본인 것만 있다
// 내 0몫 동반인은 myCompanionCount - (myShareUnits - 1)명이다
// participants와 ineligibleMemberIds는 예약자에게만 있다. null이면 응답에 키 자체가 없다
public record FinalCheckResponse(
        long gatheringId,
        int draftRevision,
        long timeSlotId,
        OffsetDateTime startsAt,
        int visitorCount,
        int shareCount,
        long totalAmount,
        int myCompanionCount,
        int myShareUnits,
        long myAmount,
        boolean confirmed,
        ShareExclusion exclusionConsent,
        RefundTerms refundTerms,
        String notice,
        boolean myAmountEligible,
        Long minimumChargeAmount,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Participant> participants,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Long> ineligibleMemberIds
) {
    // 확정 뒤 취소와 노쇼의 기준. 마지막 두 값은 본인 금액으로 계산한 위약금과 환불액
    public record RefundTerms(int freeUntilMinutesBefore, int latePenaltyPercent, int noShowPercent,
                              long noShowPenalty, long noShowRefund) {
    }

    // 예약자가 보는 명단. 다른 사람의 금액은 넣지 않는다
    public record Participant(long memberId, String name, int companionCount, boolean confirmed,
                              OffsetDateTime joinedAt) {
    }

    // 참여자의 이름과 본인 금액이 로그에 찍히지 않게 한다
    @Override
    public String toString() {
        return "FinalCheckResponse[gatheringId=" + gatheringId + "]";
    }
}

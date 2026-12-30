package com.moion.gathering.domain;

// 한 회원이 확인한 내용. 어느 분담안(주문 내용)에서, 어느 회차에, 얼마를, 몇 몫으로 내기로 했는지?
// agreedExclusion은 따로 동의한 분담 제외 내용이고, 동의할 것이 없었으면 null
public record AmountConfirmation(int draftRevision, long timeSlotId, long amount, int shareUnits,
                                 ShareExclusion agreedExclusion) {

    // 회차, 금액, 몫이 모두 같은지? 버전과 동의는 비교하지 않는다
    public boolean hasSameShare(AmountConfirmation other) {
        return timeSlotId == other.timeSlotId && amount == other.amount && shareUnits == other.shareUnits;
    }
}

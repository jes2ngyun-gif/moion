package com.moion.gathering.domain;

// 금액 확인이 지금도 유효한지, 카드로 낼 수 있는 금액인지, 노쇼 위약금이 얼마인지 판정한다. DB·HTTP 없이 계산만 한다
public final class ConfirmationPolicy {

    // 가상 매장의 시연 기준. 회차 시작 60분 전까지 취소하면 전액 환불, 그 뒤에는 위약금 15%, 일행 전원 노쇼는 20%
    public static final int FREE_CANCEL_MINUTES = 60;
    public static final int LATE_CANCEL_PENALTY_PERCENT = 15;
    public static final int NO_SHOW_PENALTY_PERCENT = 20;

    // 카드 최소 결제 금액. 결제사에서 아직 확인하지 못해 비워 둔다. 짐작한 숫자를 넣지 않는다
    public static final Long MINIMUM_CHARGE_AMOUNT = null;

    private ConfirmationPolicy() {
    }

    // latest는 저장된 마지막 확인(없으면 null), now는 지금 분담안(주문 내용)에서 확인한다면 남을 내용이다
    // 분담안(주문 내용) 버전은 같지 않아도 된다. 본인의 재확인 기준보다 뒤에 확인했고 내용이 같으면 그대로 유효하다
    public static boolean isConfirmed(AmountConfirmation latest, AmountConfirmation now, int reconfirmFrom) {
        if (latest == null
                || latest.draftRevision() < reconfirmFrom || latest.draftRevision() > now.draftRevision()) {
            return false;
        }
        boolean sameShare = latest.timeSlotId() == now.timeSlotId()
                && latest.amount() == now.amount()
                && latest.shareUnits() == now.shareUnits();
        boolean agreed = now.agreedExclusion() == null
                || now.agreedExclusion().equals(latest.agreedExclusion());
        return sameShare && agreed;
    }

    // 0원은 카드로 결제할 수 없다. 최소 금액이 확인됐으면 그 금액과 같은 것까지는 결제할 수 있다
    public static boolean isChargeable(long amount, Long minimumChargeAmount) {
        return amount > 0 && (minimumChargeAmount == null || amount >= minimumChargeAmount);
    }

    // 20%는 5분의 1이다. 원 미만은 버려진다. 예: 16,666원 -> 3,333원
    public static long noShowPenalty(long amount) {
        return amount / 5;
    }
}

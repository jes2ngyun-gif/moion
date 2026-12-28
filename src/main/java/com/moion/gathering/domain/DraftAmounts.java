package com.moion.gathering.domain;

import java.util.List;
import java.util.Map;

// 같은 참여 명단으로 메뉴를 바꾸기 전과 후의 총액을 나눠, 본인 금액이 달라진 회원을 찾는다
public final class DraftAmounts {

    private DraftAmounts() {
    }

    // 결과는 회원 번호 오름차순. 총액이 바뀌어도 본인 금액이 그대로인 회원은 들어가지 않는다
    // 예: 3명이 60,000원에서 60,001원이 되면 나머지 1원을 내는 예약자만 바뀐다
    public static List<Long> changedMembers(long oldTotal, long newTotal, long hostMemberId,
                                           Map<Long, Integer> unitsByMember) {
        Map<Long, Long> before = split(oldTotal, hostMemberId, unitsByMember);
        Map<Long, Long> after = split(newTotal, hostMemberId, unitsByMember);
        return before.keySet().stream()
                // Long 객체는 !=로 비교하면 값이 같아도 다르다고 나올 수 있어 equals로 비교한다
                .filter(memberId -> !before.get(memberId).equals(after.get(memberId)))
                .sorted()
                .toList();
    }

    // 나눈 금액을 다시 더해 총액과 맞는지 확인한다. 1원이라도 다르면 저장하지 않고 멈춘다
    private static Map<Long, Long> split(long total, long hostMemberId, Map<Long, Integer> unitsByMember) {
        Map<Long, Long> amounts = ShareCalculator.split(total, hostMemberId, unitsByMember);
        long sum = 0;
        for (long amount : amounts.values()) {
            sum = Math.addExact(sum, amount);
        }
        if (sum != total) {
            throw new IllegalStateException("참여자별 금액의 합이 총액과 다릅니다. total=" + total + ", sum=" + sum);
        }
        return amounts;
    }
}

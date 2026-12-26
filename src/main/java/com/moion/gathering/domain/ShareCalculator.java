package com.moion.gathering.domain;

import java.util.HashMap;
import java.util.Map;

// 총액을 몫대로 나눈다. DB·HTTP 없이 계산만 한다
// 예: 100,000원을 6몫으로 나누면 예약자 16,670원, 나머지 5명 각 16,666원
public final class ShareCalculator {

    private ShareCalculator() {
    }

    // unitsByMember는 회원 번호별 몫(본인 1몫 + 동반인 몫). 결과는 회원 번호별 결제 예정액.
    public static Map<Long, Long> split(long totalAmount, long hostMemberId, Map<Long, Integer> unitsByMember) {

        if (totalAmount < 0) {
            throw new IllegalArgumentException("총액은 0 이상이어야 한다");
        }
        if (!unitsByMember.containsKey(hostMemberId)) {
            throw new IllegalArgumentException("나머지를 부담할 예약자가 참여자에 없다");
        }
        long totalUnits = 0;
        for (int units : unitsByMember.values()) {
            if (units < 1) {
                throw new IllegalArgumentException("결제하는 회원은 1몫 이상이어야 한다");
            }
            totalUnits += units;
        }

        long unitPrice = totalAmount / totalUnits;
        long remainder = totalAmount % totalUnits;
        Map<Long, Long> amounts = new HashMap<>();
        unitsByMember.forEach((memberId, units) -> amounts.put(memberId, unitPrice * units));
        // 나누어떨어지지 않는 원 단위 나머지는 예약자가 낸다. 그래야 합계가 총액과 정확히 같다
        amounts.merge(hostMemberId, remainder, Long::sum);
        return amounts;
    }
}

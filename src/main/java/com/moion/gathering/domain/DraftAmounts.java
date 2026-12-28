package com.moion.gathering.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 총액을 참여 명단으로 나눠 두 가지를 비교한다
// 메뉴를 바꾸기 전과 후, 그리고 동반인을 분담에서 빼기 전과 후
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

    // 동반인을 분담에서 빼서 더 내게 된 회원만 담는다. 비교 기준은 같은 총액을 모든 방문자가 1몫씩 나눈 금액이다
    // 예: 120,000원을 8명이 15,000원씩 -> 동반인 2명을 빼면 20,000원씩. 메뉴를 더 담아 오른 금액은 여기에 들어가지 않는다
    public static Map<Long, ShareExclusion> shareExclusions(long total, long hostMemberId,
                                                            Map<Long, Integer> visitorsByMember,
                                                            Map<Long, Integer> unitsByMember) {
        int excluded = 0;
        for (Map.Entry<Long, Integer> visitors : visitorsByMember.entrySet()) {
            excluded += visitors.getValue() - unitsByMember.get(visitors.getKey());
        }
        if (excluded == 0) {
            return Map.of();
        }
        String reason = "동반인 " + excluded + "명 분담 제외";
        Map<Long, Long> before = split(total, hostMemberId, visitorsByMember);
        Map<Long, Long> after = split(total, hostMemberId, unitsByMember);
        Map<Long, ShareExclusion> exclusions = new HashMap<>();
        after.forEach((memberId, amount) -> {
            if (amount > before.get(memberId)) {
                exclusions.put(memberId, new ShareExclusion(before.get(memberId), amount, reason));
            }
        });
        return exclusions;
    }

    // 회원 번호별 금액. 나눈 금액을 다시 더해 총액과 맞는지 확인하고, 1원이라도 다르면 멈춘다
    public static Map<Long, Long> split(long total, long hostMemberId, Map<Long, Integer> unitsByMember) {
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

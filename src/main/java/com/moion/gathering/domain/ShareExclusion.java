package com.moion.gathering.domain;

// 동반인을 분담에서 빼서 더 내게 된 회원의 금액 변화. 전원이 1몫씩 낼 때의 금액 -> 지금 금액
public record ShareExclusion(long beforeAmount, long afterAmount, String reason) {
}

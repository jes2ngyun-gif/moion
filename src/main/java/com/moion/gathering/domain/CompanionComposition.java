package com.moion.gathering.domain;

// 한 회원이 데려올 동반인 구성. 전체 인원과 그중 1몫을 내는 인원만 센다. 나머지는 분담에서 뺀 0몫이다
// 이름과 순서는 저장하지 않으므로 [0, 1]과 [1, 0]은 같은 구성이다
public record CompanionComposition(int count, int oneCount) {
}

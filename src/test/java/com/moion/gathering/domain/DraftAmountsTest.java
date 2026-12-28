package com.moion.gathering.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// 1원은 나눗셈 경계를 보기 위한 검산용 금액이다
class DraftAmountsTest {

    private static final long HOST = 2;
    private static final Map<Long, Integer> THREE = Map.of(1L, 1, HOST, 1, 3L, 1);

    @Test
    @DisplayName("60,000원에서 1원이 늘면 나머지를 내는 예약자만, 6명이 5인분에서 6인분으로 바꾸면 전원이 바뀐다")
    void findsOnlyMembersWhoseAmountChanged() {
        assertThat(DraftAmounts.changedMembers(60_000, 60_001, HOST, THREE)).containsExactly(HOST);

        Map<Long, Integer> six = Map.of(1L, 1, 2L, 1, 3L, 1, 4L, 1, 5L, 1, 6L, 1);
        assertThat(DraftAmounts.changedMembers(100_000, 120_000, HOST, six))
                .isEqualTo(List.of(1L, 2L, 3L, 4L, 5L, 6L));
    }

    @Test
    @DisplayName("60,002원에서 1원이 늘면 예약자는 1원 줄고 나머지는 1원 늘어, 금액이 줄어든 예약자도 포함된다")
    void includesMemberWhoseAmountDecreased() {
        assertThat(DraftAmounts.changedMembers(60_002, 60_003, HOST, THREE)).containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("총액이 같으면 아무도 없고, 128원을 넘는 같은 금액도 다르다고 보지 않는다")
    void returnsNobodyWhenAmountsAreSame() {
        assertThat(DraftAmounts.changedMembers(0, 0, HOST, THREE)).isEmpty();
        assertThat(DraftAmounts.changedMembers(9_000_000, 9_000_000, HOST, THREE)).isEmpty();
    }

    @Test
    @DisplayName("예약자가 없는 명단이나 음수 총액으로는 계산하지 않는다")
    void rejectsBrokenInput() {
        assertThatThrownBy(() -> DraftAmounts.changedMembers(0, 100, 99, THREE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DraftAmounts.changedMembers(-1, 100, HOST, THREE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("120,000원에서 C의 동반인 3명 중 2명을 분담에서 빼면, 더 내게 된 4명만 15,000원에서 20,000원으로 나온다")
    void findsOnlyMembersWhoPayMoreAfterExclusion() {
        Map<Long, Integer> visitors = Map.of(1L, 1, HOST, 1, 3L, 4, 4L, 1, 5L, 1);
        Map<Long, Integer> units = Map.of(1L, 1, HOST, 1, 3L, 2, 4L, 1, 5L, 1);
        ShareExclusion more = new ShareExclusion(15_000, 20_000, "동반인 2명 분담 제외");

        // 동반인을 데려온 3번은 60,000원에서 40,000원으로 줄어 동의할 것이 없다
        assertThat(DraftAmounts.split(120_000, HOST, units)).containsEntry(3L, 40_000L);
        assertThat(DraftAmounts.shareExclusions(120_000, HOST, visitors, units))
                .isEqualTo(Map.of(1L, more, HOST, more, 4L, more, 5L, more));
    }

    @Test
    @DisplayName("분담에서 뺀 동반인이 없거나 총액이 0원이면 더 내게 된 사람도 없다")
    void returnsNoExclusionWhenNobodyPaysMore() {
        Map<Long, Integer> withCompanion = Map.of(1L, 1, HOST, 2, 3L, 1);
        assertThat(DraftAmounts.shareExclusions(100_000, HOST, THREE, THREE)).isEmpty();
        assertThat(DraftAmounts.shareExclusions(100_000, HOST, withCompanion, withCompanion)).isEmpty();
        assertThat(DraftAmounts.shareExclusions(0, HOST, withCompanion, THREE)).isEmpty();
    }
}

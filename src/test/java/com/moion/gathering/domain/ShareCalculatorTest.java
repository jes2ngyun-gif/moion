package com.moion.gathering.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// DB 없이 분담 금액만 검산한다. 1은 예약자다
class ShareCalculatorTest {

    private static final long HOST = 1;

    @Test
    @DisplayName("100,000원을 6명이 나누면 예약자 16,670원, 나머지 5명은 16,666원이다")
    void givesRemainderToHost() {
        Map<Long, Long> amounts = ShareCalculator.split(100_000, HOST,
                Map.of(1L, 1, 2L, 1, 3L, 1, 4L, 1, 5L, 1, 6L, 1));

        assertThat(amounts).isEqualTo(Map.of(1L, 16_670L, 2L, 16_666L, 3L, 16_666L,
                4L, 16_666L, 5L, 16_666L, 6L, 16_666L));
        assertThat(sum(amounts)).isEqualTo(100_000);
    }

    @Test
    @DisplayName("동반인 몫은 데려온 사람이 낸다. 0몫 동반인은 금액에 들어가지 않는다")
    void addsCompanionUnitsToTheirPayer() {
        // 5명 중 3번이 동반인 3명을 데려왔다. 모두 1몫이면 4몫, 둘을 0몫으로 정하면 2몫이다
        Map<Long, Long> allShared = ShareCalculator.split(120_000, HOST, Map.of(1L, 1, 2L, 1, 3L, 4, 4L, 1, 5L, 1));
        Map<Long, Long> twoExcluded = ShareCalculator.split(120_000, HOST, Map.of(1L, 1, 2L, 1, 3L, 2, 4L, 1, 5L, 1));

        assertThat(allShared).isEqualTo(Map.of(1L, 15_000L, 2L, 15_000L, 3L, 60_000L, 4L, 15_000L, 5L, 15_000L));
        assertThat(twoExcluded).isEqualTo(Map.of(1L, 20_000L, 2L, 20_000L, 3L, 40_000L, 4L, 20_000L, 5L, 20_000L));
    }

    @Test
    @DisplayName("한 명이 더 들어올 때 10,000원은 3명 모두, 10원은 예약자를 뺀 2명만 금액이 바뀐다")
    void showsWhoseAmountChanges() {
        Map<Long, Integer> three = Map.of(1L, 1, 2L, 1, 3L, 1);
        Map<Long, Integer> four = Map.of(1L, 1, 2L, 1, 3L, 1, 4L, 1);

        assertThat(ShareCalculator.split(10_000, HOST, three)).isEqualTo(Map.of(1L, 3_334L, 2L, 3_333L, 3L, 3_333L));
        assertThat(ShareCalculator.split(10_000, HOST, four))
                .isEqualTo(Map.of(1L, 2_500L, 2L, 2_500L, 3L, 2_500L, 4L, 2_500L));
        // 정수 나눗셈 검산용 금액이다
        assertThat(ShareCalculator.split(10, HOST, three)).isEqualTo(Map.of(1L, 4L, 2L, 3L, 3L, 3L));
        assertThat(ShareCalculator.split(10, HOST, four)).isEqualTo(Map.of(1L, 4L, 2L, 2L, 3L, 2L, 4L, 2L));
    }

    @Test
    @DisplayName("빈 장바구니는 모두 0원이고, 1몫부터 40몫까지 어떤 금액이든 합계가 총액과 같다")
    void alwaysAddsUpToTotal() {
        assertThat(ShareCalculator.split(0, HOST, Map.of(1L, 1, 2L, 3))).isEqualTo(Map.of(1L, 0L, 2L, 0L));
        for (int units = 1; units <= 39; units++) {
            for (long total : new long[] {1, 999, 100_001, 3_333_333, Long.MAX_VALUE}) {
                assertThat(sum(ShareCalculator.split(total, HOST, Map.of(1L, 1, 2L, units)))).isEqualTo(total);
            }
        }
    }

    @Test
    @DisplayName("음수 총액, 0몫 결제자, 예약자가 없는 명단은 계산하지 않는다")
    void rejectsBrokenInput() {
        assertThatThrownBy(() -> ShareCalculator.split(-1, HOST, Map.of(1L, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ShareCalculator.split(100, HOST, Map.of(1L, 1, 2L, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ShareCalculator.split(100, HOST, Map.of(2L, 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static long sum(Map<Long, Long> amounts) {
        return amounts.values().stream().mapToLong(Long::longValue).sum();
    }
}

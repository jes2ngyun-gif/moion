package com.moion.gathering.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConfirmationPolicyTest {

    private static final long SLOT = 5;
    private static final ShareExclusion EXCLUSION = new ShareExclusion(15_000, 20_000, "동반인 2명 분담 제외");
    // 분담안(주문 내용) 8에서 1몫으로 20,000원을 낸다
    private static final AmountConfirmation NOW = new AmountConfirmation(8, SLOT, 20_000, 1, null);
    private static final AmountConfirmation NOW_WITH_EXCLUSION =
            new AmountConfirmation(8, SLOT, 20_000, 1, EXCLUSION);

    @ParameterizedTest(name = "분담안(주문 내용) {0}에서 확인, 재확인 기준 {1} -> {2}")
    @DisplayName("재확인 기준부터 지금 버전까지의 확인만 유효하다. 버전만 올라갔으면 다시 확인하지 않는다")
    @CsvSource({"7, 7, true", "7, 1, true", "8, 8, true", "7, 8, false", "9, 1, false"})
    void acceptsConfirmationWithinRange(int confirmedAt, int reconfirmFrom, boolean expected) {
        AmountConfirmation latest = new AmountConfirmation(confirmedAt, SLOT, 20_000, 1, null);

        assertThat(ConfirmationPolicy.isConfirmed(latest, NOW, reconfirmFrom)).isEqualTo(expected);
    }

    @Test
    @DisplayName("확인한 적이 없거나 회차, 금액, 몫 중 하나라도 다르면 확인하지 않은 것이다")
    void rejectsMissingOrDifferentConfirmation() {
        assertThat(ConfirmationPolicy.isConfirmed(null, NOW, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(
                new AmountConfirmation(8, SLOT + 1, 20_000, 1, null), NOW, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(
                new AmountConfirmation(8, SLOT, 20_001, 1, null), NOW, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(
                new AmountConfirmation(8, SLOT, 20_000, 2, null), NOW, 1)).isFalse();
    }

    @Test
    @DisplayName("분담 제외로 더 내게 됐으면 전후 금액과 이유까지 같은 동의가 있어야 하고, 동의할 것이 없으면 옛 동의는 보지 않는다")
    void requiresMatchingConsentOnlyWhenNeeded() {
        assertThat(ConfirmationPolicy.isConfirmed(NOW_WITH_EXCLUSION, NOW_WITH_EXCLUSION, 1)).isTrue();
        assertThat(ConfirmationPolicy.isConfirmed(NOW, NOW_WITH_EXCLUSION, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(agreed(15_001, 20_000, "동반인 2명 분담 제외"),
                NOW_WITH_EXCLUSION, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(agreed(15_000, 20_001, "동반인 2명 분담 제외"),
                NOW_WITH_EXCLUSION, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(agreed(15_000, 20_000, "동반인 1명 분담 제외"),
                NOW_WITH_EXCLUSION, 1)).isFalse();
        assertThat(ConfirmationPolicy.isConfirmed(NOW_WITH_EXCLUSION, NOW, 1)).isTrue();
    }

    @Test
    @DisplayName("0원은 항상 결제할 수 없고, 최소 금액이 확인됐으면 같은 금액은 되고 1원 모자라면 안 된다")
    void checksChargeableAmount() {
        // 최소 금액은 경계를 보기 위해 넣은 값이다. 실제 결제사의 최소 금액이 아니다
        long minimum = 700;
        assertThat(ConfirmationPolicy.isChargeable(0, null)).isFalse();
        assertThat(ConfirmationPolicy.isChargeable(1, null)).isTrue();
        assertThat(ConfirmationPolicy.isChargeable(0, minimum)).isFalse();
        assertThat(ConfirmationPolicy.isChargeable(minimum - 1, minimum)).isFalse();
        assertThat(ConfirmationPolicy.isChargeable(minimum, minimum)).isTrue();
    }

    @ParameterizedTest(name = "{0}원 -> 위약금 {1}원")
    @DisplayName("노쇼 위약금은 20%에서 원 미만을 버린다. 아주 큰 금액에서도 음수가 되지 않는다")
    @CsvSource({"20000, 4000", "16666, 3333", "16667, 3333", "4, 0", "0, 0",
            "9223372036854775807, 1844674407370955161"})
    void dropsFractionOfNoShowPenalty(long amount, long penalty) {
        assertThat(ConfirmationPolicy.noShowPenalty(amount)).isEqualTo(penalty);
    }

    private static AmountConfirmation agreed(long before, long after, String reason) {
        return new AmountConfirmation(8, SLOT, 20_000, 1, new ShareExclusion(before, after, reason));
    }
}

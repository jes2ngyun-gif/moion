package com.moion.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DiHasherTest {

    @Test
    @DisplayName("키가 비었거나 공백뿐이거나 32자 미만이면 만들 수 없다")
    void rejectsWeakKey() {
        assertThatThrownBy(() -> new DiHasher("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new DiHasher(" ".repeat(40))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new DiHasher("k".repeat(31))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("같은 키·같은 DI는 같은 소문자 16진수 64자, 다른 DI는 다른 값")
    void hashesDiWithKey() {
        DiHasher hasher = new DiHasher("k".repeat(32));

        String first = hasher.hash("DI-1");

        assertThat(first).matches("[0-9a-f]{64}");
        assertThat(hasher.hash("DI-1")).isEqualTo(first);
        assertThat(hasher.hash("DI-2")).isNotEqualTo(first);
    }
}
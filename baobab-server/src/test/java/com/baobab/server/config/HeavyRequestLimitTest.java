package com.baobab.server.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HeavyRequestLimitTest {
    @Test
    void eachPersonHasTheirOwnHeavyRequestAllowance() {
        HeavyRequestLimit limit = new HeavyRequestLimit(3);
        for (int i = 0; i < 3; i++) assertThat(limit.consume("default/a@example.org")).isZero();
        assertThat(limit.consume("default/a@example.org")).isPositive();
        assertThat(limit.consume("default/b@example.org")).isZero();
        assertThat(limit.consume("other/a@example.org")).isZero();
    }
}

package com.example.botsdemo.hooks;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SupplierRequestHooksTest {
    @Test
    void onlyTheSaveThatMakesARequestReadyStartsTheBot() {
        assertThat(SupplierRequestHooks.becameReady("Ready", "Draft")).isTrue();
        assertThat(SupplierRequestHooks.becameReady("Ready", null)).isTrue();
        assertThat(SupplierRequestHooks.becameReady("Ready", "Ready")).isFalse();
        assertThat(SupplierRequestHooks.becameReady("Draft", null)).isFalse();
    }
}

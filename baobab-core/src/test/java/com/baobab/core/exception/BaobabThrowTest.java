package com.baobab.core.exception;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabThrowTest {

    @Test
    void shouldThrowValidationExceptionViaConvenienceHelper() {
        assertThatThrownBy(() -> BaobabThrow.validation("Loan amount must be positive"))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessage("Loan amount must be positive");
    }
}

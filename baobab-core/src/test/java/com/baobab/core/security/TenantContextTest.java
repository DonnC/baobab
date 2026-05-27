package com.baobab.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantContextTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldExposeCurrentExecutionUntilCleared() {
        TenantExecution execution = new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false);

        TenantContext.setCurrent(execution);

        assertThat(TenantContext.requireCurrent()).isEqualTo(execution);
        assertThat(TenantContext.requireTenantId()).isEqualTo("tenant-a");
    }

    @Test
    void shouldThrowWhenNoExecutionIsActive() {
        assertThatThrownBy(TenantContext::requireCurrent)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No tenant execution");
    }
}


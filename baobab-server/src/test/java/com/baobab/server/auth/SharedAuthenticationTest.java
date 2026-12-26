package com.baobab.server.auth;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharedAuthenticationTest {
    final Clock clock = mock(Clock.class);
    final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:auth_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));

    SharedAuthenticationTest() {
        when(clock.instant()).thenReturn(Instant.parse("2026-10-03T00:00:00Z"));
        when(clock.millis()).thenAnswer(call -> clock.instant().toEpochMilli());
    }
    @Test void loginLimitsAreSharedAndResetAfterWindow() {
        var first = new LoginRateLimiter(clock, 2, 10, 60, new SharedAuthenticationDatabase(jdbc));
        var second = new LoginRateLimiter(clock, 2, 10, 60, new SharedAuthenticationDatabase(jdbc));
        assertThat(first.account("tenant-a", "ALICE").allowed()).isTrue();
        assertThat(second.account("tenant-a", "alice").allowed()).isTrue();
        assertThat(first.account("tenant-a", "alice").allowed()).isFalse();
        assertThat(second.account("tenant-b", "alice").allowed()).isTrue();
        when(clock.instant()).thenReturn(Instant.parse("2026-10-03T00:01:01Z"));
        assertThat(second.account("tenant-a", "alice").allowed()).isTrue();
    }
    @Test void localLimiterBoundsKeysAndDoesNotForgetBlockedAccountsUnderPressure() {
        var limits = new LoginRateLimiter(clock, 2, 2, 60, null, 2);
        assertThat(limits.account("tenant-a", "alice").allowed()).isTrue();
        assertThat(limits.account("tenant-a", "alice").allowed()).isTrue();
        assertThat(limits.account("tenant-a", "bob").allowed()).isTrue();
        // Full: a newcomer is never refused; the counter that is not blocking anyone (bob) makes room.
        assertThat(limits.account("tenant-a", "new").allowed()).isTrue();
        assertThat(limits.account("tenant-a", "alice").allowed()).isFalse();
    }
}

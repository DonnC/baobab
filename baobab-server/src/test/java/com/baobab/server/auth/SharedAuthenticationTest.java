package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharedAuthenticationTest {
    final Clock clock = mock(Clock.class);
    final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:auth_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
    final ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
    final BaobabAuthenticatedUser user = new BaobabAuthenticatedUser("id", "alice", "alice@example.org", "Alice",
            "tenant-a", Set.of("Developer"), Collections.singletonMap("optional", null));

    SharedAuthenticationTest() {
        when(clock.instant()).thenReturn(Instant.parse("2026-10-03T00:00:00Z"));
        when(clock.millis()).thenAnswer(call -> clock.instant().toEpochMilli());
    }
    JdbcBaobabSessionStore node() {
        return new JdbcBaobabSessionStore(jdbc, mapper, clock, Duration.ofMinutes(15), 2);
    }
    @Test void sessionsSurviveNodeRestartAndRevocationIsSharedAndTenantBound() {
        var first = node();
        var login = first.issue(user);
        var second = node();
        assertThat(second.resolve(login.accessToken(), "tenant-a")).contains(user);
        assertThat(second.resolve(login.accessToken(), "tenant-b")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT token_hash FROM baobab_auth_sessions", String.class))
                .doesNotContain(login.accessToken());
        second.revoke(login.accessToken());
        assertThat(first.resolve(login.accessToken(), "tenant-a")).isEmpty();
    }
    @Test void capacityIsSharedAndExpiredSessionsAreReclaimed() {
        var first = node(); var second = node();
        var token = first.issue(user).accessToken(); second.issue(user);
        assertThatThrownBy(() -> first.issue(user)).isInstanceOf(IllegalStateException.class);
        when(clock.instant()).thenReturn(Instant.parse("2026-10-03T00:16:00Z"));
        assertThat(second.resolve(token, "tenant-a")).isEmpty();
        assertThatCode(() -> second.issue(user)).doesNotThrowAnyException();
    }
    @Test void concurrentNodesCannotExceedGlobalCapacity() throws Exception {
        var first = node(); var second = node();
        ExecutorService workers = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) tasks.add(() -> {
                try { (Thread.currentThread().threadId() % 2 == 0 ? first : second).issue(user); return true; }
                catch (IllegalStateException exception) { return false; }
            });
            long issued = 0;
            for (var future : workers.invokeAll(tasks)) if (future.get()) issued++;
            assertThat(issued).isEqualTo(2);
        } finally { workers.shutdownNow(); }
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
        var limits = new LoginRateLimiter(clock, 1, 2, 60, null, 2);
        assertThat(limits.account("tenant-a", "alice").allowed()).isTrue();
        assertThat(limits.account("tenant-a", "bob").allowed()).isTrue();
        assertThat(limits.account("tenant-a", "new").allowed()).isFalse();
        assertThat(limits.account("tenant-a", "alice").allowed()).isFalse();
    }
}

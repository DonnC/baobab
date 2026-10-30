package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabSessionStoreTest {

    private final MutableClock clock = new MutableClock();
    private final BaobabSessionStore store = new BaobabSessionStore(clock, Duration.ofMinutes(15), Duration.ofHours(1), 10);
    private final BaobabAuthenticatedUser user = new BaobabAuthenticatedUser("id", "alice", "alice@example.org", null,
            "default", Set.of(), Map.of());

    @Test
    void activityKeepsASessionAliveAndIdlenessEndsIt() {
        String token = store.issue(user).accessToken();
        for (int minute = 0; minute < 50; minute += 10) {
            clock.advance(Duration.ofMinutes(10));
            assertThat(store.resolve(token, "default")).isPresent();
        }
        clock.advance(Duration.ofMinutes(16));
        assertThat(store.resolve(token, "default")).isEmpty();
    }

    @Test
    void noSessionOutlivesItsMaximumLifetime() {
        String token = store.issue(user).accessToken();
        for (int minute = 0; minute < 55; minute += 5) {
            clock.advance(Duration.ofMinutes(5));
            assertThat(store.resolve(token, "default")).isPresent();
        }
        clock.advance(Duration.ofMinutes(6));
        assertThat(store.resolve(token, "default")).isEmpty();
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}

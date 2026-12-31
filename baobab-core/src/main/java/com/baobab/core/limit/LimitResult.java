package com.baobab.core.limit;

import java.time.Duration;

/**
 * What a limit said about one hit.
 *
 * @param allowed    whether this hit was allowed and counted
 * @param limit      the most allowed in the window
 * @param remaining  how many more would be allowed now
 * @param retryAfter when refused, how long to wait before trying again; zero when allowed
 * @param resetAfter how long until the count is empty again
 */
public record LimitResult(boolean allowed, long limit, long remaining, Duration retryAfter, Duration resetAfter) {

    /** Seconds to wait, rounded up, as {@code Retry-After} sends them; 0 when allowed. */
    public long retryAfterSeconds() {
        return allowed ? 0 : Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }
}

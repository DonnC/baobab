package com.baobab.core.shared;

import com.baobab.core.exception.BaobabValidationException;
import java.time.Duration;

/**
 * Caps on what goes into the shared store: the largest value, in characters of JSON, and the longest expiry. A value
 * over the cap is simply not kept (a cache miss next time); a longer expiry is shortened to the cap.
 */
public record SharedLimits(int maxValueChars, Duration maxTtl) {

    public SharedLimits {
        if (maxValueChars < 1 || maxTtl == null || !maxTtl.isPositive()) {
            throw new IllegalArgumentException("Shared limits need a positive value size and expiry.");
        }
    }

    /** {@code ttl}, no longer than the cap; refuses a missing or non-positive expiry. */
    public Duration ttl(Duration ttl) {
        if (ttl == null || !ttl.isPositive()) {
            throw new BaobabValidationException("A shared value needs an expiry longer than zero.");
        }
        return ttl.compareTo(maxTtl) > 0 ? maxTtl : ttl;
    }
}

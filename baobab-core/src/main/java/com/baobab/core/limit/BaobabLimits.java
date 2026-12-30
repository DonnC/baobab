package com.baobab.core.limit;

import com.baobab.core.shared.BaobabSharedStore;
import java.time.Clock;
import java.time.Duration;

/**
 * Limits counted on every server of the site (Redis), kept apart for each workspace. Reached through
 * {@code Baobab.limits()}; on a REST method or server method, {@code @BaobabRateLimit} does the same per person.
 *
 * <pre>{@code
 * // At most 100 quotes a minute per customer, in any minute, on all servers together.
 * Baobab.limits().rate("billing.quote", 100, Duration.ofMinutes(1)).require(customerId);
 *
 * // Five wrong PINs, then locked for 15 minutes from the first wrong one.
 * BaobabLimit pins = Baobab.limits().attempts("teller.pin", 5, Duration.ofMinutes(15));
 * if (pins.reached(cardId)) refuse();
 * if (!pinIsRight) pins.hit(cardId); else pins.reset(cardId);
 * }</pre>
 */
public final class BaobabLimits {

    private final BaobabSharedStore store;
    private final Clock clock;

    public BaobabLimits(BaobabSharedStore store) {
        this(store, Clock.systemUTC());
    }

    public BaobabLimits(BaobabSharedStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** At most {@code max} in any {@code window} (a sliding window). */
    public BaobabLimit rate(String name, long max, Duration window) {
        return new BaobabLimit(store, clock, name, BaobabLimit.Kind.RATE, max, window, null);
    }

    /** At most {@code max} attempts, counted from the first; once used up, refused until {@code window} after it. */
    public BaobabLimit attempts(String name, long max, Duration window) {
        return new BaobabLimit(store, clock, name, BaobabLimit.Kind.ATTEMPTS, max, window, null);
    }
}

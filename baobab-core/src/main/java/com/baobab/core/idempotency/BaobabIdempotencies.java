package com.baobab.core.idempotency;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedLimits;
import java.time.Duration;

/** Makes {@link BaobabIdempotency} parts; reached through {@code Baobab.idempotent(name, kept)}. */
public final class BaobabIdempotencies {

    /** How long a repeat waits for a first call still running, by default. */
    public static final Duration DEFAULT_WAIT = Duration.ofSeconds(30);

    private final BaobabSharedStore store;
    private final SharedLimits limits;

    public BaobabIdempotencies(BaobabSharedStore store, SharedLimits limits) {
        this.store = store;
        this.limits = limits;
    }

    public BaobabIdempotency named(String name, Duration kept) {
        return new BaobabIdempotency(store, limits, name, kept, DEFAULT_WAIT);
    }
}

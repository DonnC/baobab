package com.baobab.core.lock;

import com.baobab.core.shared.BaobabSharedStore;
import java.time.Duration;

/**
 * A lock held across every server of the site until it is closed or its lease runs out. Use it in
 * try-with-resources; {@link #renew()} keeps it for longer work, or use {@code BaobabLocks.withLock}, which renews by
 * itself.
 */
public final class BaobabLock implements AutoCloseable {

    private final BaobabSharedStore store;
    private final String key;
    private final String name;
    private final String token;
    private final Duration lease;
    private volatile boolean released;

    BaobabLock(BaobabSharedStore store, String key, String name, String token, Duration lease) {
        this.store = store;
        this.key = key;
        this.name = name;
        this.token = token;
        this.lease = lease;
    }

    /** Starts a new lease; false when the lock was already lost (released, or its lease ran out and someone took it). */
    public boolean renew() {
        return !released && store.expireIfEquals(key, token, lease);
    }

    /** Releases the lock if this holder still has it. */
    @Override
    public void close() {
        if (!released) {
            released = true;
            store.deleteIfEquals(key, token);
        }
    }

    public String name() {
        return name;
    }

    public Duration lease() {
        return lease;
    }
}

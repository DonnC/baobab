package com.baobab.core.lock;

import java.time.Duration;

import com.baobab.core.shared.BaobabSharedStore;

/** One of the places {@link BaobabLocks#tryPermit} hands out; close it when the work ends, or its lease ends it. */
public final class BaobabPermit implements AutoCloseable {
    private final BaobabSharedStore store;
    private final String key;
    private final String holder;
    private final String name;
    private final Duration lease;
    private final int atMost;

    BaobabPermit(BaobabSharedStore store, String key, String holder, String name, Duration lease, int atMost) {
        this.store = store;
        this.key = key;
        this.holder = holder;
        this.name = name;
        this.lease = lease;
        this.atMost = atMost;
    }

    /** How long each lease lasts; renew within it for longer work. */
    public Duration lease() {
        return lease;
    }

    /** Starts a new lease; false when the place was lost (its lease ran out and the places filled up). */
    public boolean renew() {
        try {
            return store.permitTake(key, holder, lease, atMost);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public String name() {
        return name;
    }

    /** Gives the place back. Safe to call more than once. */
    @Override
    public void close() {
        try {
            store.entryDelete(key, holder);
        } catch (RuntimeException unavailable) {
            // The lease ends it.
        }
    }
}

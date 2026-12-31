package com.baobab.core.lock;

import com.baobab.core.shared.BaobabSharedStore;

/** One of the places {@link BaobabLocks#tryPermit} hands out; close it when the work ends, or its lease ends it. */
public final class BaobabPermit implements AutoCloseable {
    private final BaobabSharedStore store;
    private final String key;
    private final String holder;
    private final String name;

    BaobabPermit(BaobabSharedStore store, String key, String holder, String name) {
        this.store = store;
        this.key = key;
        this.holder = holder;
        this.name = name;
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

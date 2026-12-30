package com.baobab.core.cache;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedLimits;

/** Hands out {@link BaobabCache}s; reach it through {@code Baobab.cache(name)}. */
public class BaobabSharedCaches {

    private final BaobabSharedStore store;
    private final SharedLimits limits;

    public BaobabSharedCaches(BaobabSharedStore store, SharedLimits limits) {
        this.store = store;
        this.limits = limits;
    }

    /** The current workspace's entries of the cache called {@code name}. */
    public BaobabCache named(String name) {
        return new BaobabCache(store, limits, name, null, false);
    }
}

package com.baobab.core.cache;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.shared.SharedLimits;
import java.util.Collection;
import java.util.List;

/** Hands out {@link BaobabCache}s; reach it through {@code Baobab.cache(name)}. */
public class BaobabSharedCaches {

    private final BaobabSharedStore store;
    private final SharedLimits limits;
    private final CacheCounts counts = new CacheCounts();

    public BaobabSharedCaches(BaobabSharedStore store, SharedLimits limits) {
        this.store = store;
        this.limits = limits;
    }

    /** The current workspace's entries of the cache called {@code name}. */
    public BaobabCache named(String name) {
        return new BaobabCache(store, limits, name, null, false, counts);
    }

    /** How each cache has been used on this server since it started. */
    public List<CacheUse> uses() {
        return counts.snapshot();
    }

    /**
     * Drops every entry of the cache called {@code name} in the given scopes (workspace ids, or {@code site}), every
     * person's included; the number dropped. Each is worked out again when next asked for.
     */
    public long clear(String name, Collection<String> scopes) {
        long dropped = 0;
        for (String scope : scopes) dropped += store.deleteByPrefix(SharedKeys.prefix(scope, "cache", name));
        return dropped;
    }
}

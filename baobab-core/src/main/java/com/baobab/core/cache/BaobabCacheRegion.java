package com.baobab.core.cache;

import java.time.Duration;
import java.util.Optional;

public interface BaobabCacheRegion {

    Optional<Object> get(String key);

    default <T> Optional<T> get(String key, Class<T> type) {
        return get(key).map(type::cast);
    }

    void put(String key, Object value);

    void put(String key, Object value, Duration ttl);

    /** Removes {@code key} for the current tenant in a tenant region, or for everyone in a global one. */
    void evict(String key);

    /**
     * Removes {@code key} for every tenant. Use it when a change applies to all tenants, such as a document's
     * design, while the cached value is built per tenant. In a global region it is the same as {@link #evict}.
     */
    void evictEverywhere(String key);

    void clear();
}

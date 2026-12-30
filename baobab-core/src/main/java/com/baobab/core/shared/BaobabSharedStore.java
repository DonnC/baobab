package com.baobab.core.shared;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Short-lived values every server of a site sees: Redis in a deployment, memory for a single local server. Caches,
 * locks and the other shared parts sit on this; apps use those ({@code Baobab.cache()}, {@code Baobab.locks()}), not
 * this store.
 *
 * <p>Keys come from {@link SharedKeys}; the store puts the site's prefix in front, so several sites can share one
 * Redis. Every value has an expiry.
 */
public interface BaobabSharedStore {

    @Nullable String get(String key);

    void set(String key, String value, Duration ttl);

    /** Sets the value only when the key is missing; true when it was set. */
    boolean setIfAbsent(String key, String value, Duration ttl);

    /** True when the key existed. */
    boolean delete(String key);

    /** Deletes the key only while it still holds {@code expected}, in one step; true when it did. */
    boolean deleteIfEquals(String key, String expected);

    /** Gives the key a new expiry only while it still holds {@code expected}, in one step; true when it did. */
    boolean expireIfEquals(String key, String expected, Duration ttl);

    /** Deletes every key starting with {@code prefix}, a batch at a time; the number deleted. */
    long deleteByPrefix(String prefix);

    /** True when other servers see the same values (Redis); false for memory on this server only. */
    boolean sharedBetweenServers();
}

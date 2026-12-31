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

    /** Several values in one round trip, in the order asked; null where a key is missing. */
    java.util.List<@Nullable String> getAll(java.util.List<String> keys);

    /** Adds {@code by} to a whole-number value (0 when missing) in one step; a new value expires after {@code ttl}. */
    long increment(String key, long by, Duration ttl);

    /**
     * A sliding-window hit, in one step: counts {@code cost} in {@code current} unless
     * {@code previous × previousWeight + current + cost} would pass {@code limit}. Returns
     * {@code [1 allowed or 0, current count, previous count]}; a new current window expires after {@code ttl}.
     */
    long[] rateHit(String current, String previous, long limit, long cost, double previousWeight, Duration ttl);

    /**
     * A counted attempt, in one step: counts {@code cost} unless the count already reached {@code limit}. The count
     * starts with the first attempt and ends {@code window} later. Returns
     * {@code [1 allowed or 0, count, milliseconds until it ends]}.
     */
    long[] attemptHit(String key, long limit, long cost, Duration window);

    /** {@code [count, milliseconds until it ends]} without counting; {@code [0, 0]} when nothing is counted. */
    long[] attemptPeek(String key);

    /** True when other servers see the same values (Redis); false for memory on this server only. */
    /** Most entries one group holds; {@link #entryPut} does not add beyond it. */
    int MAX_GROUP_ENTRIES = 1_000;

    /**
     * Puts one entry in a group, with its own expiry: such as who has a record open, one entry a person. The group lasts
     * as long as its longest entry. A new entry in a full group ({@link #MAX_GROUP_ENTRIES}) is not kept.
     */
    void entryPut(String key, String entry, String value, Duration ttl);

    /** A group's live entries, entry to value; empty when there are none. */
    java.util.Map<String, String> entries(String key);

    /** Removes one entry from a group. */
    boolean entryDelete(String key, String entry);

        boolean sharedBetweenServers();
}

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

    /** Reads a value and deletes it in one step, so only one caller ever gets it; {@code null} when absent. */
    @Nullable String getAndDelete(String key);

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

    /**
     * Adds {@code holder} to the group at {@code key} for {@code lease}, in one step, only while fewer than {@code max}
     * live holders are in it; true when added. Holders leave with {@link #entryDelete} or when their lease ends.
     */
    boolean permitTake(String key, String holder, Duration lease, int max);

        /**
     * Appends to a stream and returns the entry's id. The stream keeps about its newest {@code maxLength} entries.
     */
    String streamAdd(String key, String value, long maxLength);

    /**
     * Entries the group has not been given yet, at most {@code count}, now pending for {@code consumer} until acknowledged.
     * A group is created at the stream's end the first time it reads, so it starts with what is added from then on.
     */
    java.util.List<StreamEntry> streamRead(String key, String group, String consumer, int count);

    /** Entries given to any consumer of the group at least {@code idle} ago and never acknowledged, now given to {@code consumer}. */
    java.util.List<StreamEntry> streamClaim(String key, String group, String consumer, Duration idle, int count);

    /** The group is done with these entries. */
    void streamAck(String key, String group, java.util.List<String> ids);

    /** Entries after {@code after} (from the start when null), oldest first, at most {@code count}. */
    java.util.List<StreamEntry> streamRange(String key, @Nullable String after, int count);

        boolean sharedBetweenServers();

    // Rankings (a sorted set in Redis) and unique counts (a HyperLogLog in Redis).

    /**
     * Adds {@code delta} to a member's score, creating it at {@code delta}. Keeps at most {@code keep} members, dropping
     * the lowest, and the whole ranking for {@code ttl} after its last change. Returns the member's new score.
     */
    double rankAdd(String key, String member, double delta, int keep, Duration ttl);

    /** The highest-scored members, highest first; at most {@code count}. */
    java.util.List<Ranked> rankTop(String key, int count);

    /** A member's score, or {@code null} when it is not ranked. */
    @Nullable Double rankScore(String key, String member);

    /** Takes a member out of a ranking. */
    boolean rankRemove(String key, String member);

    /** Counts a member once in a unique count, kept for {@code ttl} after its last change; {@code true} if it was new. */
    boolean uniqueAdd(String key, String member, Duration ttl);

    /**
     * How many different members the counts hold together, each counted once. Redis estimates this (about 0.8%
     * error, a fixed 12 KB per count, whatever the number of members); the memory store counts exactly.
     */
    long uniqueCount(java.util.List<String> keys);
}

package com.baobab.server.auth;

import java.time.Clock;
import java.util.*;

/** Bounded fixed-window login protection. Keys contain digests, never credentials or raw account names. */
public class LoginRateLimiter {
    private record Bucket(int attempts, long expiresAt, int limit) { Bucket(int attempts, long expiresAt) { this(attempts, expiresAt, Integer.MAX_VALUE); } boolean full() { return attempts >= limit; } }
    public record Decision(boolean allowed, long retryAfterSeconds) { }
    private final Clock clock;
    private final int accountLimit, addressLimit, capacity;
    private final long windowMillis;
    private final SharedAuthenticationDatabase database;
    private final Map<String, Bucket> buckets = new HashMap<>();
    private volatile java.util.function.ToIntFunction<String> workspaceLimit = tenant -> Integer.MAX_VALUE;

    /**
     * Lets each workspace allow fewer wrong passwords per account than the server does (System Settings). It never
     * allows more; a failure to read it keeps the server's limit.
     */
    public void limitAccountsBy(java.util.function.ToIntFunction<String> limit) {
        this.workspaceLimit = limit == null ? tenant -> Integer.MAX_VALUE : limit;
    }

    private int accountLimit(String tenant) {
        try {
            return Math.max(1, Math.min(accountLimit, workspaceLimit.applyAsInt(tenant)));
        } catch (RuntimeException unreadable) {
            return accountLimit;
        }
    }
    public LoginRateLimiter(Clock clock, int accountLimit, int addressLimit, long seconds, SharedAuthenticationDatabase database) {
        this(clock, accountLimit, addressLimit, seconds, database, 10000);
    }
    public LoginRateLimiter(Clock clock, int accountLimit, int addressLimit, long seconds, SharedAuthenticationDatabase database, int capacity) {
        if (accountLimit < 1 || addressLimit < 1 || seconds < 1 || seconds > 86400 || capacity < 1)
            throw new IllegalArgumentException("Invalid login limit configuration");
        this.clock = clock; this.accountLimit = accountLimit; this.addressLimit = addressLimit;
        this.windowMillis = seconds * 1000; this.database = database; this.capacity = capacity;
    }
    public Decision account(String tenant, String username) {
        return consume("account/" + tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT), accountLimit(tenant));
    }
    /**
     * A signed-in person confirming their password or changing it. Its own counters, so nobody else's sign-in or
     * verification attempts can stop someone changing a leaked password.
     */
    public Decision passwordCheck(String tenant, String username) {
        return consume("password/" + tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT), accountLimit(tenant));
    }
    /** Starting or completing a sign-in verification or enrolment for an address someone typed: its own counters. */
    public Decision verification(String tenant, String username) {
        return consume("verify/" + tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT), accountLimit(tenant));
    }
    public Decision address(String address) { return consume("address/" + address, addressLimit); }
    /**
     * A sign-in: limited per account from each address, so someone guessing cannot lock the real person out from
     * elsewhere, and per account overall at ten times that, so guessing spread over many addresses still stops.
     */
    public Decision signIn(String tenant, String username, String address) {
        String account = tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT);
        int limit = accountLimit(tenant);
        Decision near = consume("account-from/" + account + "/" + address, limit);
        if (!near.allowed()) return near;
        return consume("account/" + account, limit * 10);
    }
    /**
     * A wrong API or connected-app secret, counted per address only: a client id is whatever the caller typed, so
     * counting by it would let one caller create a counter per invented id.
     */
    public Decision clientFailure(String tenant, String address) {
        return consume(clientKey(tenant, address), accountLimit * 2);
    }
    /** Whether this address has used up its wrong-secret tries. */
    public boolean clientBlocked(String tenant, String address) {
        return peekBlocked(clientKey(tenant, address), accountLimit * 2);
    }
    private static String clientKey(String tenant, String address) {
        return "client/" + tenant.length() + ":" + tenant + "/" + address;
    }
    /** Whether a bucket is already full, without counting this request. */
    public synchronized boolean peekBlocked(String value) {
        return peekBlocked(value, accountLimit);
    }
    private synchronized boolean peekBlocked(String value, int limit) {
        String key = digest(value);
        long now = clock.millis();
        if (database == null) {
            Bucket bucket = buckets.get(key);
            return bucket != null && bucket.expiresAt() > now && bucket.attempts() >= limit;
        }
        var attempts = database.jdbc.queryForList("SELECT attempts FROM baobab_auth_rate_limits WHERE bucket_hash = ? AND expires_at > ?", Integer.class, key, now);
        return !attempts.isEmpty() && attempts.getFirst() >= limit;
    }
    private synchronized Decision consume(String value, int limit) {
        String key = digest(value);
        long now = clock.millis();
        if (database == null) {
            buckets.values().removeIf(bucket -> bucket.expiresAt() <= now);
            Bucket bucket = buckets.get(key);
            if (bucket == null) {
                // Full: make room by dropping the counter that protects least (fewest tries, then soonest to expire),
                // never by refusing newcomers, so filling the table cannot stop other people signing in.
                if (buckets.size() >= capacity) {
                    buckets.entrySet().stream()
                            .min(java.util.Comparator.comparing((Map.Entry<String, Bucket> entry) -> entry.getValue().full())
                                    .thenComparingInt(entry -> entry.getValue().attempts())
                                    .thenComparingLong(entry -> entry.getValue().expiresAt()))
                            .map(Map.Entry::getKey).ifPresent(buckets::remove);
                }
                buckets.put(key, new Bucket(1, now + windowMillis, limit));
                return new Decision(true, 0);
            }
            if (bucket.attempts() >= limit) return blocked(bucket.expiresAt(), now);
            buckets.put(key, new Bucket(bucket.attempts() + 1, bucket.expiresAt(), limit));
            return new Decision(true, 0);
        }
        return database.locked(2, () -> {
            database.jdbc.update("DELETE FROM baobab_auth_rate_limits WHERE expires_at <= ?", now);
            var matches = database.jdbc.query("SELECT attempts, expires_at FROM baobab_auth_rate_limits WHERE bucket_hash = ?",
                    (row, index) -> new Bucket(row.getInt(1), row.getLong(2)), key);
            if (matches.isEmpty()) {
                long stored = database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_rate_limits", Long.class);
                if (stored >= capacity) {
                    // As above: drop the least protective counters rather than refuse a newcomer.
                    var drop = database.jdbc.queryForList("SELECT bucket_hash FROM baobab_auth_rate_limits ORDER BY attempts, expires_at",
                            String.class).stream().limit(stored - capacity + 1).toList();
                    for (String hash : drop) database.jdbc.update("DELETE FROM baobab_auth_rate_limits WHERE bucket_hash = ?", hash);
                }
                database.jdbc.update("INSERT INTO baobab_auth_rate_limits(bucket_hash, attempts, expires_at) VALUES (?,?,?)", key, 1, now + windowMillis);
                return new Decision(true, 0);
            }
            Bucket bucket = matches.get(0);
            if (bucket.attempts() >= limit) return blocked(bucket.expiresAt(), now);
            database.jdbc.update("UPDATE baobab_auth_rate_limits SET attempts = attempts + 1 WHERE bucket_hash = ?", key);
            return new Decision(true, 0);
        });
    }
    private Decision blocked(long expiry, long now) { return new Decision(false, Math.max(1, (expiry - now + 999) / 1000)); }
    private static String digest(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

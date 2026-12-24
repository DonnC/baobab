package com.baobab.server.auth;

import java.time.Clock;
import java.util.*;

/** Bounded fixed-window login protection. Keys contain digests, never credentials or raw account names. */
public class LoginRateLimiter {
    private record Bucket(int attempts, long expiresAt) { }
    public record Decision(boolean allowed, long retryAfterSeconds) { }
    private final Clock clock;
    private final int accountLimit, addressLimit, capacity;
    private final long windowMillis;
    private final SharedAuthenticationDatabase database;
    private final Map<String, Bucket> buckets = new HashMap<>();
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
        return consume("account/" + tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT), accountLimit);
    }
    public Decision address(String address) { return consume("address/" + address, addressLimit); }
    /**
     * A sign-in: limited per account from each address, so someone guessing cannot lock the real person out from
     * elsewhere, and per account overall at ten times that, so guessing spread over many addresses still stops.
     */
    public Decision signIn(String tenant, String username, String address) {
        String account = tenant.length() + ":" + tenant + "/" + username.trim().toLowerCase(Locale.ROOT);
        Decision near = consume("account-from/" + account + "/" + address, accountLimit);
        if (!near.allowed()) return near;
        return consume("account/" + account, accountLimit * 10);
    }
    /** A wrong API secret, per client and address. */
    public Decision clientFailure(String tenant, String clientId, String address) {
        return consume("client/" + tenant + "/" + clientId + "/" + address, accountLimit);
    }
    /** Whether a bucket is already full, without counting this request. */
    public synchronized boolean peekBlocked(String value) {
        String key = digest(value);
        long now = clock.millis();
        if (database == null) {
            Bucket bucket = buckets.get(key);
            return bucket != null && bucket.expiresAt() > now && bucket.attempts() >= accountLimit;
        }
        var attempts = database.jdbc.queryForList("SELECT attempts FROM baobab_auth_rate_limits WHERE bucket_hash = ? AND expires_at > ?", Integer.class, key, now);
        return !attempts.isEmpty() && attempts.getFirst() >= accountLimit;
    }
    private synchronized Decision consume(String value, int limit) {
        String key = digest(value);
        long now = clock.millis();
        if (database == null) {
            buckets.values().removeIf(bucket -> bucket.expiresAt() <= now);
            Bucket bucket = buckets.get(key);
            if (bucket == null) {
                if (buckets.size() >= capacity) return new Decision(false, windowMillis / 1000);
                buckets.put(key, new Bucket(1, now + windowMillis));
                return new Decision(true, 0);
            }
            if (bucket.attempts() >= limit) return blocked(bucket.expiresAt(), now);
            buckets.put(key, new Bucket(bucket.attempts() + 1, bucket.expiresAt()));
            return new Decision(true, 0);
        }
        return database.locked(2, () -> {
            database.jdbc.update("DELETE FROM baobab_auth_rate_limits WHERE expires_at <= ?", now);
            var matches = database.jdbc.query("SELECT attempts, expires_at FROM baobab_auth_rate_limits WHERE bucket_hash = ?",
                    (row, index) -> new Bucket(row.getInt(1), row.getLong(2)), key);
            if (matches.isEmpty()) {
                if (database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_rate_limits", Long.class) >= capacity)
                    return new Decision(false, windowMillis / 1000);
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

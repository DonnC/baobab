package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Bounded, single-process opaque sessions. Only token digests are retained. Restart revokes all.
 * A session expires after {@code idleTimeout} without use, and in any case {@code maxLifetime} after sign-in.
 */
public class BaobabSessionStore {
    public static final Duration DEFAULT_MAX_LIFETIME = Duration.ofHours(12);

    private final Map<String, StoredSession> sessions = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Duration idleTimeout;
    private final Duration maxLifetime;
    private final int capacity;

    public BaobabSessionStore(Clock clock, Duration idleTimeout, int capacity) {
        this(clock, idleTimeout, DEFAULT_MAX_LIFETIME, capacity);
    }

    public BaobabSessionStore(Clock clock, Duration idleTimeout, Duration maxLifetime, int capacity) {
        if (idleTimeout.isNegative() || idleTimeout.isZero() || capacity < 1) throw new IllegalArgumentException("Invalid session settings");
        this.clock = clock; this.idleTimeout = idleTimeout; this.capacity = capacity;
        this.maxLifetime = maxLifetime.compareTo(idleTimeout) < 0 ? idleTimeout : maxLifetime;
    }
    public synchronized LoginSession issue(BaobabAuthenticatedUser user) {
        sessions.values().removeIf(session -> !session.expiresAt().isAfter(clock.instant()));
        if (sessions.size() >= capacity) throw new IllegalStateException("Session capacity exhausted");
        String token = newToken();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(idleTimeout);
        sessions.put(digest(token), new StoredSession(user, expiresAt, now.plus(maxLifetime)));
        return new LoginSession(token, "Bearer", expiresAt, user);
    }
    public synchronized Optional<BaobabAuthenticatedUser> resolve(String token, String tenant) {
        if (token == null || token.length() != 43) return Optional.empty();
        String key = digest(token);
        StoredSession session = sessions.get(key);
        if (session == null) return Optional.empty();
        Instant now = clock.instant();
        if (!session.expiresAt().isAfter(now)) { sessions.remove(key); return Optional.empty(); }
        if (!session.user().tenantId().equals(tenant)) return Optional.empty();
        Instant extended = extendedExpiry(session.expiresAt(), session.absoluteExpiresAt(), now);
        if (extended != null) sessions.put(key, new StoredSession(session.user(), extended, session.absoluteExpiresAt()));
        return Optional.of(session.user());
    }
    public synchronized void revoke(String token) { if (token != null) sessions.remove(digest(token)); }

    public Duration maxLifetime() { return maxLifetime; }

    /**
     * The new expiry once half the idle timeout has passed since the last extension, or null. Extending
     * at most twice per timeout keeps a busy session from writing on every request.
     */
    protected Instant extendedExpiry(Instant expiresAt, Instant absoluteExpiresAt, Instant now) {
        if (expiresAt.isAfter(now.plus(idleTimeout.dividedBy(2)))) return null;
        Instant next = now.plus(idleTimeout);
        next = next.isAfter(absoluteExpiresAt) ? absoluteExpiresAt : next;
        return next.isAfter(expiresAt) ? next : null;
    }
    protected String newToken() {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    protected Duration idleTimeout() { return idleTimeout; }
    protected static String digest(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private record StoredSession(BaobabAuthenticatedUser user, Instant expiresAt, Instant absoluteExpiresAt) { }
    public record LoginSession(String accessToken, String tokenType, Instant expiresAt, BaobabAuthenticatedUser user) {
        @Override public String toString() { return "LoginSession[accessToken=[REDACTED], expiresAt=" + expiresAt + "]"; }
    }
}

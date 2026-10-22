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

/** Bounded, single-process opaque sessions. Only token digests are retained. Restart revokes all. */
public class BaobabSessionStore {
    private final Map<String, StoredSession> sessions = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Duration ttl;
    private final int capacity;
    public BaobabSessionStore(Clock clock, Duration ttl, int capacity) {
        if (ttl.isNegative() || ttl.isZero() || capacity < 1) throw new IllegalArgumentException("Invalid session settings");
        this.clock = clock; this.ttl = ttl; this.capacity = capacity;
    }
    public synchronized LoginSession issue(BaobabAuthenticatedUser user) {
        sessions.values().removeIf(session -> !session.expiresAt().isAfter(clock.instant()));
        if (sessions.size() >= capacity) throw new IllegalStateException("Session capacity exhausted");
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(ttl);
        sessions.put(digest(token), new StoredSession(user, expiresAt));
        return new LoginSession(token, "Bearer", expiresAt, user);
    }
    public synchronized Optional<BaobabAuthenticatedUser> resolve(String token, String tenant) {
        if (token == null || token.length() != 43) return Optional.empty();
        String key = digest(token);
        StoredSession session = sessions.get(key);
        if (session == null) return Optional.empty();
        if (!session.expiresAt().isAfter(clock.instant())) { sessions.remove(key); return Optional.empty(); }
        return session.user().tenantId().equals(tenant) ? Optional.of(session.user()) : Optional.empty();
    }
    public synchronized void revoke(String token) { if (token != null) sessions.remove(digest(token)); }
    protected static String digest(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private record StoredSession(BaobabAuthenticatedUser user, Instant expiresAt) { }
    public record LoginSession(String accessToken, String tokenType, Instant expiresAt, BaobabAuthenticatedUser user) {
        @Override public String toString() { return "LoginSession[accessToken=[REDACTED], expiresAt=" + expiresAt + "]"; }
    }
}

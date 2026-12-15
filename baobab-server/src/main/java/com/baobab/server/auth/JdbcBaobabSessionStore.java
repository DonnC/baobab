package com.baobab.server.auth;

import tools.jackson.core.JacksonException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Shared opaque sessions: no node-local cache, so revocation is visible to all replicas. */
public final class JdbcBaobabSessionStore extends BaobabSessionStore {
    private final SharedAuthenticationDatabase database;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final int capacity;

    public JdbcBaobabSessionStore(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock, Duration idleTimeout, int capacity) {
        this(jdbc, mapper, clock, idleTimeout, DEFAULT_MAX_LIFETIME, capacity);
    }

    public JdbcBaobabSessionStore(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock, Duration idleTimeout,
            Duration maxLifetime, int capacity) {
        super(clock, idleTimeout, maxLifetime, capacity);
        this.database = new SharedAuthenticationDatabase(jdbc);
        this.mapper = mapper; this.clock = clock; this.capacity = capacity;
    }
    @Override public LoginSession issue(BaobabAuthenticatedUser user) {
        if (user.tenantId().length() > 100) throw new IllegalArgumentException("Invalid tenant");
        final String identity;
        try {
            identity = mapper.writeValueAsString(user);
            if (identity.getBytes(StandardCharsets.UTF_8).length > 65536) throw new IllegalArgumentException("Identity too large");
        } catch (JacksonException exception) { throw new IllegalStateException("Cannot encode session identity"); }
        return database.locked(1, () -> {
            long now = clock.millis();
            database.jdbc.update("DELETE FROM baobab_auth_sessions WHERE expires_at <= ?", now);
            if (database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_sessions", Long.class) >= capacity)
                throw new IllegalStateException("Session capacity exhausted");
            String token = newToken();
            Instant issuedAt = clock.instant();
            Instant expiry = issuedAt.plus(idleTimeout());
            database.jdbc.update("INSERT INTO baobab_auth_sessions(token_hash, tenant_id, identity_json, expires_at, absolute_expires_at) VALUES (?,?,?,?,?)",
                    digest(token), user.tenantId(), identity, expiry.toEpochMilli(), issuedAt.plus(maxLifetime()).toEpochMilli());
            return new LoginSession(token, "Bearer", expiry, user);
        });
    }
    @Override public Optional<BaobabAuthenticatedUser> resolve(String token, String tenant) {
        if (token == null || token.length() != 43) return Optional.empty();
        String key = digest(token);
        Instant now = clock.instant();
        var rows = database.jdbc.query(
                "SELECT identity_json, expires_at, absolute_expires_at FROM baobab_auth_sessions WHERE token_hash = ? AND tenant_id = ? AND expires_at > ?",
                (row, index) -> new StoredRow(row.getString(1), row.getLong(2), row.getLong(3)), key, tenant, now.toEpochMilli());
        if (rows.isEmpty()) return Optional.empty();
        StoredRow stored = rows.get(0);
        final BaobabAuthenticatedUser user;
        try { user = mapper.readValue(stored.identity(), BaobabAuthenticatedUser.class); }
        catch (JacksonException exception) { throw new IllegalStateException("Invalid stored session identity"); }
        if (!tenant.equals(user.tenantId())) return Optional.empty();
        Instant extended = extendedExpiry(Instant.ofEpochMilli(stored.expiresAt()), Instant.ofEpochMilli(stored.absoluteExpiresAt()), now);
        if (extended != null) {
            database.jdbc.update("UPDATE baobab_auth_sessions SET expires_at = ? WHERE token_hash = ? AND expires_at < ?",
                    extended.toEpochMilli(), key, extended.toEpochMilli());
        }
        return Optional.of(user);
    }
    @Override public void revoke(String token) {
        if (token != null) database.jdbc.update("DELETE FROM baobab_auth_sessions WHERE token_hash = ?", digest(token));
    }

    private record StoredRow(String identity, long expiresAt, long absoluteExpiresAt) { }
}

package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;

/** Shared opaque sessions: no node-local cache, so revocation is visible to all replicas. */
public final class JdbcBaobabSessionStore extends BaobabSessionStore {
    private final SharedAuthenticationDatabase database;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Duration ttl;
    private final int capacity;
    private final SecureRandom random = new SecureRandom();
    public JdbcBaobabSessionStore(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock, Duration ttl, int capacity) {
        super(clock, ttl, capacity);
        this.database = new SharedAuthenticationDatabase(jdbc);
        this.mapper = mapper; this.clock = clock; this.ttl = ttl; this.capacity = capacity;
    }
    @Override public LoginSession issue(BaobabAuthenticatedUser user) {
        if (user.tenantId().length() > 100) throw new IllegalArgumentException("Invalid tenant");
        final String identity;
        try {
            identity = mapper.writeValueAsString(user);
            if (identity.getBytes(StandardCharsets.UTF_8).length > 65536) throw new IllegalArgumentException("Identity too large");
        } catch (java.io.IOException exception) { throw new IllegalStateException("Cannot encode session identity"); }
        return database.locked(1, () -> {
            long now = clock.millis();
            database.jdbc.update("DELETE FROM baobab_auth_sessions WHERE expires_at <= ?", now);
            if (database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_sessions", Long.class) >= capacity)
                throw new IllegalStateException("Session capacity exhausted");
            byte[] bytes = new byte[32]; random.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            Instant expiry = clock.instant().plus(ttl);
            database.jdbc.update("INSERT INTO baobab_auth_sessions(token_hash, tenant_id, identity_json, expires_at) VALUES (?,?,?,?)",
                    digest(token), user.tenantId(), identity, expiry.toEpochMilli());
            return new LoginSession(token, "Bearer", expiry, user);
        });
    }
    @Override public Optional<BaobabAuthenticatedUser> resolve(String token, String tenant) {
        if (token == null || token.length() != 43) return Optional.empty();
        var identities = database.jdbc.query("SELECT identity_json FROM baobab_auth_sessions WHERE token_hash = ? AND tenant_id = ? AND expires_at > ?",
                (row, index) -> row.getString(1), digest(token), tenant, clock.millis());
        if (identities.isEmpty()) return Optional.empty();
        try {
            var user = mapper.readValue(identities.get(0), BaobabAuthenticatedUser.class);
            return tenant.equals(user.tenantId()) ? Optional.of(user) : Optional.empty();
        } catch (java.io.IOException exception) { throw new IllegalStateException("Invalid stored session identity"); }
    }
    @Override public void revoke(String token) {
        if (token != null) database.jdbc.update("DELETE FROM baobab_auth_sessions WHERE token_hash = ?", digest(token));
    }
}

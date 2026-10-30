package com.baobab.server.auth;

import com.baobab.core.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Private credential infrastructure; never document fields, audit payloads or public metadata. */
public final class LocalBaobabCredentials {
    private final SharedAuthenticationDatabase database;
    private final PasswordEncoder encoder;
    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final String dummyHash;

    public LocalBaobabCredentials(JdbcTemplate jdbc, PasswordEncoder encoder,
            BaobabSecurityService security, ObjectMapper mapper) {
        this.database = new SharedAuthenticationDatabase(jdbc);
        this.encoder = encoder;
        this.security = security;
        this.mapper = mapper;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
        database.jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_auth_credentials (tenant_id VARCHAR(100) NOT NULL, user_name VARCHAR(254) NOT NULL, password_hash VARCHAR(100) NOT NULL, PRIMARY KEY (tenant_id, user_name))");
    }

    public BaobabAuthenticatedUser authenticate(String tenant, String username, String password) {
        if (tenant == null || tenant.isBlank() || tenant.length() > 100 || username == null || username.length() > 254
                || password == null || password.isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw rejected();
        String name = username.strip().toLowerCase(Locale.ROOT);
        var hashes = database.jdbc.queryForList("SELECT password_hash FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", String.class, tenant, name);
        boolean matches = encoder.matches(password, hashes.isEmpty() ? dummyHash : hashes.get(0));
        if (!matches || hashes.isEmpty()) throw rejected();
        var snapshot = security.resolveSnapshot(tenant, name, false);
        var user = snapshot.currentUser();
        if (user == null || !user.enabled() || !"Active".equals(user.status()) || !name.equalsIgnoreCase(user.email())) throw rejected();
        return new BaobabAuthenticatedUser(user.actor(), user.email(), user.email(), user.displayName(),
                tenant, Set.copyOf(snapshot.roles()), Map.of("source", BaobabSecurityService.LOCAL_IDENTITY_SOURCE));
    }

    /** Initialize missing accounts only, transactionally; reruns never overwrite operator credentials. */
    public void bootstrap(String tenant, Path file) throws Exception {
        if (file == null || !Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return;
        if (tenant == null || tenant.isBlank() || tenant.length() > 100 || Files.isSymbolicLink(file)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4096)
            throw new IllegalArgumentException("Invalid local authentication bootstrap file");
        var hashes = mapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
        if (!hashes.isObject() || hashes.size() != 2) throw new IllegalArgumentException("Bootstrap requires admin and test BCrypt hashes");
        for (String key : List.of("admin", "test")) {
            String hash = hashes.path(key).asText("");
            if (!hash.matches("\\$2[aby]\\$(10|11|12|13|14)\\$[./A-Za-z0-9]{53}"))
                throw new IllegalArgumentException("Bootstrap requires BCrypt cost 10-14 hashes, not plaintext passwords");
        }
        database.locked(1, () -> {
            seed(tenant, BaobabSecurityService.ADMIN_EMAIL, hashes.path("admin").asText());
            seed(tenant, BaobabSecurityService.DEVELOPER_EMAIL, hashes.path("test").asText());
            return null;
        });
        Files.delete(file);
    }
    private void seed(String tenant, String name, String hash) {
        Integer count = database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", Integer.class, tenant, name);
        if (count == 0) database.jdbc.update("INSERT INTO baobab_auth_credentials (tenant_id, user_name, password_hash) VALUES (?, ?, ?)", tenant, name, hash);
    }
    private BadCredentialsException rejected() { return new BadCredentialsException("Invalid credentials"); }
}

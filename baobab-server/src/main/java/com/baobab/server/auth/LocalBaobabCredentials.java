package com.baobab.server.auth;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;

import com.baobab.core.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Private credential infrastructure; never document fields, audit payloads or public metadata. */
public final class LocalBaobabCredentials implements BaobabCredentialManager {
    private final SharedAuthenticationDatabase database;
    private final PasswordEncoder encoder;
    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final String dummyHash;
    private final int minimumLength;

    public LocalBaobabCredentials(JdbcTemplate jdbc, PasswordEncoder encoder,
            BaobabSecurityService security, ObjectMapper mapper) {
        this(jdbc, encoder, security, mapper, 12);
    }

    public LocalBaobabCredentials(JdbcTemplate jdbc, PasswordEncoder encoder,
            BaobabSecurityService security, ObjectMapper mapper, int minimumLength) {
        this.minimumLength = Math.max(8, minimumLength);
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

    @Override
    public void changePassword(String tenant, String username, String currentPassword, String newPassword) {
        String name = normalize(username);
        var hashes = database.jdbc.queryForList("SELECT password_hash FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", String.class, tenant, name);
        boolean matches = currentPassword != null && currentPassword.getBytes(StandardCharsets.UTF_8).length <= 72
                && encoder.matches(currentPassword, hashes.isEmpty() ? dummyHash : hashes.get(0));
        if (!matches || hashes.isEmpty()) throw new BaobabPermissionDeniedException("The current password is not correct");
        if (newPassword != null && newPassword.equals(currentPassword))
            throw new BaobabValidationException("Choose a password different from the current one");
        store(tenant, name, newPassword);
    }

    @Override
    public void setPassword(String tenant, String username, String newPassword) {
        String name = normalize(username);
        var user = security.resolveSnapshot(tenant, name, false).currentUser();
        if (user == null || !name.equalsIgnoreCase(user.email()))
            throw new BaobabValidationException("There is no user " + username + " to set a password for");
        store(tenant, name, newPassword);
    }

    /** Keep credentials attached to the same User when its primary email/name changes. */
    @com.baobab.core.hooks.BaobabHook(resource = "User", event = com.baobab.core.hooks.HookEvent.BEFORE_SAVE)
    public void userRenamed(com.baobab.core.hooks.HookContext context) {
        if (context.oldDocument() == null) return;
        String previous = String.valueOf(context.oldDocument().fieldValue("email"));
        String current = String.valueOf(context.document().fieldValue("email"));
        if (previous.equalsIgnoreCase(current)) return;
        // The User lifecycle has already checked email uniqueness; this participates in its transaction.
        database.jdbc.update("DELETE FROM baobab_auth_credentials WHERE tenant_id=? AND user_name=? AND EXISTS (SELECT 1 FROM baobab_auth_credentials WHERE tenant_id=? AND user_name=?)",
                context.tenantId(),current,context.tenantId(),previous);
        database.jdbc.update("UPDATE baobab_auth_credentials SET user_name=? WHERE tenant_id=? AND user_name=?",current,context.tenantId(),previous);
    }

    private void store(String tenant, String name, String password) {
        requireStrong(name, password);
        String hash = encoder.encode(password);
        database.locked(1, () -> {
            database.jdbc.update("DELETE FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", tenant, name);
            database.jdbc.update("INSERT INTO baobab_auth_credentials (tenant_id, user_name, password_hash) VALUES (?, ?, ?)", tenant, name, hash);
            return null;
        });
    }

    private void requireStrong(String name, String password) {
        if (password == null || password.length() < minimumLength)
            throw new BaobabValidationException("Use at least " + minimumLength + " characters");
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new BaobabValidationException("Use at most 72 bytes; long passphrases are cut off beyond that");
        String localPart = name.split("@")[0];
        if (password.isBlank() || password.equalsIgnoreCase(name)
                || (localPart.length() >= 4 && password.toLowerCase(Locale.ROOT).contains(localPart)))
            throw new BaobabValidationException("Don't base the password on the user name");
    }

    private static String normalize(String username) {
        if (username == null || username.isBlank() || username.length() > 254) throw new BaobabValidationException("A user name is required");
        return username.strip().toLowerCase(Locale.ROOT);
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

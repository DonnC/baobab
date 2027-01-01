package com.baobab.server.auth;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.settings.BaobabSettingsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.core.JacksonException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;

import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;

/** Private credential infrastructure; never document fields, audit payloads or public metadata. */
public final class LocalBaobabCredentials implements BaobabCredentialManager {
    /** Identity metadata flag: the session may only change its password until it does. */
    public static final String PASSWORD_CHANGE_REQUIRED = "passwordChangeRequired";
    private static final Logger log = LoggerFactory.getLogger(LocalBaobabCredentials.class);
    private static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SharedAuthenticationDatabase database;
    private final PasswordEncoder encoder;
    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final String dummyHash;
    private final int minimumLength;
    private BaobabSettingsProvider settings;

    /** Lets a workspace's System Settings ask for longer passwords than the server does. */
    @Autowired(required = false)
    void useSettings(BaobabSettingsProvider settings) {
        this.settings = settings;
    }

    /** The shortest password this workspace accepts: the server's, or longer when System Settings ask. */
    int minimumLength(String tenant) {
        if (settings == null) return minimumLength;
        try {
            return Math.max(minimumLength, settings.of(tenant).security().passwordMinLength());
        } catch (RuntimeException unreadable) {
            return minimumLength;
        }
    }
    private volatile Path initialPasswordsFile;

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
        database.jdbc.execute("ALTER TABLE baobab_auth_credentials ADD COLUMN IF NOT EXISTS must_change BOOLEAN DEFAULT FALSE NOT NULL");
    }

    /** Whether this account has a Baobab password, without checking it. */
    public boolean hasPassword(String tenant, String username) {
        if (tenant == null || username == null) return false;
        Integer count = database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?",
                Integer.class, tenant, username.strip().toLowerCase(Locale.ROOT));
        return count != null && count > 0;
    }

    public BaobabAuthenticatedUser authenticate(String tenant, String username, String password) {
        if (tenant == null || tenant.isBlank() || tenant.length() > 100 || username == null || username.length() > 254
                || password == null || password.isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw rejected();
        String name = username.strip().toLowerCase(Locale.ROOT);
        var rows = database.jdbc.queryForList("SELECT password_hash, must_change FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", tenant, name);
        boolean matches = encoder.matches(password, rows.isEmpty() ? dummyHash : String.valueOf(rows.get(0).get("password_hash")));
        if (!matches || rows.isEmpty()) throw rejected();
        var snapshot = security.resolveSnapshot(tenant, name, false);
        var user = snapshot.currentUser();
        if (user == null || !user.enabled() || !"Active".equals(user.status()) || !name.equalsIgnoreCase(user.email())) throw rejected();
        upgradeHash(tenant, name, password, String.valueOf(rows.get(0).get("password_hash")));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", BaobabSecurityService.LOCAL_IDENTITY_SOURCE);
        if (Boolean.TRUE.equals(rows.get(0).get("must_change"))) metadata.put(PASSWORD_CHANGE_REQUIRED, true);
        return new BaobabAuthenticatedUser(user.actor(), user.email(), user.email(), user.displayName(),
                tenant, Set.copyOf(snapshot.roles()), metadata);
    }

    /** A hash made with an older algorithm or fewer rounds is replaced while the password is known. */
    private void upgradeHash(String tenant, String name, String password, String hash) {
        if (encoder.upgradeEncoding(hash)) {
            database.jdbc.update("UPDATE baobab_auth_credentials SET password_hash = ? WHERE tenant_id = ? AND user_name = ? AND password_hash = ?",
                    encoder.encode(password), tenant, name, hash);
        }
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
        store(tenant, name, newPassword, false);
        forgetInitialPassword(tenant, name);
    }

    @Override
    public void setPassword(String tenant, String username, String newPassword) {
        String name = normalize(username);
        var user = security.resolveSnapshot(tenant, name, false).currentUser();
        if (user == null || !name.equalsIgnoreCase(user.email()))
            throw new BaobabValidationException("There is no user " + username + " to set a password for");
        store(tenant, name, newPassword, false);
        forgetInitialPassword(tenant, name);
    }

    @Override
    public void requirePasswordChange(String tenant, String username) {
        database.jdbc.update("UPDATE baobab_auth_credentials SET must_change = TRUE WHERE tenant_id = ? AND user_name = ?", tenant, normalize(username));
    }

    /** Keep credentials attached to the same User when its primary email/name changes. */
    @BaobabHook(resource = "User", event = HookEvent.BEFORE_SAVE)
    public void userRenamed(HookContext context) {
        if (context.oldDocument() == null) return;
        String previous = String.valueOf(context.oldDocument().fieldValue("email"));
        String current = String.valueOf(context.document().fieldValue("email"));
        if (previous.equalsIgnoreCase(current)) return;
        // The User lifecycle has already checked email uniqueness; this participates in its transaction.
        database.jdbc.update("DELETE FROM baobab_auth_credentials WHERE tenant_id=? AND user_name=? AND EXISTS (SELECT 1 FROM baobab_auth_credentials WHERE tenant_id=? AND user_name=?)",
                context.tenantId(),current,context.tenantId(),previous);
        database.jdbc.update("UPDATE baobab_auth_credentials SET user_name=? WHERE tenant_id=? AND user_name=?",current,context.tenantId(),previous);
    }

    private void store(String tenant, String name, String password, boolean mustChange) {
        requireStrong(tenant, name, password);
        String hash = encoder.encode(password);
        database.locked(1, () -> {
            database.jdbc.update("DELETE FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", tenant, name);
            database.jdbc.update("INSERT INTO baobab_auth_credentials (tenant_id, user_name, password_hash, must_change) VALUES (?, ?, ?, ?)", tenant, name, hash, mustChange);
            return null;
        });
    }

    /** Gives a local clone's demo developer its documented password, unless the account already has one. */
    void provisionDemoDeveloper(String tenant) {
        database.locked(1, () -> {
            seed(tenant, BaobabSecurityService.DEVELOPER_EMAIL, encoder.encode("developer-secret"));
            return null;
        });
    }

    /**
     * Gives each of the default accounts that has no password a random one, once. Signing in with it forces a change.
     * The passwords are logged once and written to {@code file} (owner-only); a changed password leaves the file.
     *
     * @return the accounts that were given a password
     */
    public List<String> provisionInitialPasswords(String tenant, Path file, List<String> accounts) {
        this.initialPasswordsFile = file;
        Map<String, String> created = new LinkedHashMap<>();
        database.locked(1, () -> {
            for (String account : accounts) {
                Integer count = database.jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_credentials WHERE tenant_id = ? AND user_name = ?", Integer.class, tenant, account);
                if (count != null && count > 0) continue;
                String password = randomPassword(account);
                database.jdbc.update("INSERT INTO baobab_auth_credentials (tenant_id, user_name, password_hash, must_change) VALUES (?, ?, ?, TRUE)",
                        tenant, account, encoder.encode(password));
                created.put(account, password);
            }
            return null;
        });
        if (created.isEmpty()) return List.of();
        Map<String, String> all = new LinkedHashMap<>(readInitialPasswords());
        created.forEach((account, password) -> all.put(tenant + " " + account, password));
        writeInitialPasswords(all);
        StringBuilder banner = new StringBuilder("\n\n  Baobab created first-time passwords. Sign in and choose your own; Baobab asks you to.\n");
        created.forEach((account, password) -> banner.append("    ").append(account).append("  ").append(password).append('\n'));
        banner.append("  Also saved, readable only by this account, in ").append(file).append("\n");
        log.warn(banner.toString());
        return List.copyOf(created.keySet());
    }

    private String randomPassword(String account) {
        String localPart = account.split("@")[0].toLowerCase(Locale.ROOT);
        while (true) {
            StringBuilder password = new StringBuilder(20);
            for (int i = 0; i < 20; i++) password.append(PASSWORD_ALPHABET.charAt(RANDOM.nextInt(PASSWORD_ALPHABET.length())));
            if (!password.toString().toLowerCase(Locale.ROOT).contains(localPart)) return password.toString();
        }
    }

    private void forgetInitialPassword(String tenant, String name) {
        Path file = initialPasswordsFile;
        if (file == null || !Files.exists(file)) return;
        Map<String, String> all = new LinkedHashMap<>(readInitialPasswords());
        if (all.remove(tenant + " " + name) == null) return;
        writeInitialPasswords(all);
    }

    private synchronized Map<String, String> readInitialPasswords() {
        Path file = initialPasswordsFile;
        Map<String, String> entries = new LinkedHashMap<>();
        if (file == null || !Files.exists(file)) return entries;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] parts = line.strip().split("\\s+");
                if (parts.length == 3 && !line.startsWith("#")) entries.put(parts[0] + " " + parts[1], parts[2]);
            }
        } catch (IOException | JacksonException failure) {
            log.warn("Cannot read {}: {}", file, failure.getMessage());
        }
        return entries;
    }

    private synchronized void writeInitialPasswords(Map<String, String> entries) {
        Path file = initialPasswordsFile;
        try {
            if (entries.isEmpty()) { Files.deleteIfExists(file); return; }
            Files.createDirectories(file.getParent());
            if (!Files.exists(file) && Files.getFileStore(file.getParent()).supportsFileAttributeView("posix"))
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            StringBuilder text = new StringBuilder("# First-time passwords. Each line goes once its account chooses a new password.\n# workspace account password\n");
            entries.forEach((key, password) -> text.append(key).append(' ').append(password).append('\n'));
            Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException | JacksonException failure) {
            log.warn("Cannot update {}: {}", file, failure.getMessage());
        }
    }

    private void requireStrong(String tenant, String name, String password) {
        int shortest = minimumLength(tenant);
        if (password == null || password.length() < shortest)
            throw new BaobabValidationException("Use at least " + shortest + " characters");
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
            String hash = hashes.path(key).asString("");
            if (!hash.matches("\\$2[aby]\\$(10|11|12|13|14)\\$[./A-Za-z0-9]{53}"))
                throw new IllegalArgumentException("Bootstrap requires BCrypt cost 10-14 hashes, not plaintext passwords");
        }
        database.locked(1, () -> {
            seed(tenant, BaobabSecurityService.ADMIN_EMAIL, hashes.path("admin").asString(""));
            seed(tenant, BaobabSecurityService.DEVELOPER_EMAIL, hashes.path("test").asString(""));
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

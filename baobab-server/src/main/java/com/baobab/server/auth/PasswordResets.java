package com.baobab.server.auth;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Forgotten passwords for accounts with a Baobab password. {@link #start} emails a one-time link, valid for
 * {@link #LIFETIME}, to an enabled local account the directory has not linked, and does nothing for any other address,
 * so the answer never tells whether an account exists. {@link #finish} sets the new password with the password rules,
 * spends the link and every other open link of that person, ends their sessions and tells them. Only a SHA-256 hash
 * of each token is stored. The link points at {@code BAOBAB_PUBLIC_URL} ({@code baobab.files.public-base-url}) (never at the address a request came in on,
 * which a caller could choose), so it is sent only when that is set, or on this machine during development.
 */
@Component
public class PasswordResets {
    public static final Duration LIFETIME = Duration.ofMinutes(30);
    private static final Logger log = LoggerFactory.getLogger(PasswordResets.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    static final String TABLE = "baobab_password_reset";

    private final JdbcTemplate jdbc;
    private final org.springframework.beans.factory.ObjectProvider<LocalBaobabCredentials> credentials;
    private final BaobabIdentityUsers users;
    private final BaobabSignIn signIn;
    private final String publicUrl;

    PasswordResets(JdbcTemplate jdbc, org.springframework.beans.factory.ObjectProvider<LocalBaobabCredentials> credentials, BaobabIdentityUsers users, BaobabSignIn signIn,
                   SignInSchema tables, @Value("${baobab.files.public-base-url:}") String publicUrl) {
        this.jdbc = jdbc;
        this.credentials = credentials;
        this.users = users;
        this.signIn = signIn;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
    }

    /** Emails a reset link when {@code email} is an enabled local account; otherwise does nothing, silently. */
    public void start(String tenant, String email, String localOrigin) {
        String username = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        String base = publicUrl.isEmpty() && localOrigin != null && localOrigin.matches("https?://(localhost|127\\.0\\.0\\.1)(:\\d+)?")
                ? localOrigin : publicUrl;
        jdbc.update("DELETE FROM " + TABLE + " WHERE expires_at < ?", Timestamp.from(Instant.now()));
        if (username.isEmpty() || base.isEmpty() || !eligible(tenant, username)) {
            if (base.isEmpty()) log.warn("A password reset was asked for, but BAOBAB_PUBLIC_URL is not set, so no link can be sent");
            return;
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO " + TABLE + " (token_hash, tenant_id, username, expires_at) VALUES (?, ?, ?, ?)",
                hash(token), tenant, username, Timestamp.from(Instant.now().plus(LIFETIME)));
        String link = base + "/desk-ui/reset-password?workspace=" + java.net.URLEncoder.encode(tenant, StandardCharsets.UTF_8)
                + "&token=" + token;
        TenantContext.runAs(TenantContext.system(tenant), () -> Baobab.notify(SystemEvents.PASSWORD_RESET)
                .channels("email").to(Recipient.email(username))
                .data("email", username).data("link", link).data("minutes", LIFETIME.toMinutes()).mandatory().send());
    }

    /** Sets a new password with a link {@link #start} sent. Refuses a link that is wrong, used or older than 30 minutes. */
    public void finish(String tenant, String token, String password) {
        String tokenHash = hash(token == null ? "" : token.trim());
        List<String> found = jdbc.queryForList("SELECT username FROM " + TABLE + " WHERE token_hash = ? AND tenant_id = ? AND expires_at > ?",
                String.class, tokenHash, tenant, Timestamp.from(Instant.now()));
        if (found.isEmpty()) {
            throw new BaobabValidationException("This reset link is not valid any more. Ask for a new one.");
        }
        String username = found.get(0);
        if (!eligible(tenant, username)) {
            throw new BaobabValidationException("This reset link is not valid any more. Ask for a new one.");
        }
        credentials.getObject().setPassword(tenant, username, password);
        jdbc.update("DELETE FROM " + TABLE + " WHERE tenant_id = ? AND username = ?", tenant, username);
        signIn.endSessions(tenant, username, null);
        PasswordChanges.tellOwner(username, "with a reset link");
    }

    /** Local passwords on, enabled, with a Baobab password, and not managed by a directory. */
    private boolean eligible(String tenant, String username) {
        LocalBaobabCredentials local = credentials.getIfAvailable();
        return local != null && TenantContext.callAs(TenantContext.system(tenant), () -> local.hasPassword(tenant, username)
                && !users.isLinked(username)
                && users.localProfile(username).map(profile -> profile.enabled()).orElse(false));
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

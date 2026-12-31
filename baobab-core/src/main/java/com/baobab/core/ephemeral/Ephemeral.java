package com.baobab.core.ephemeral;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * One set of short-lived values. Each lapses {@link #keptFor(Duration)} after it was put (10 minutes by default, up to
 * a day). {@link #issue(String)} and {@link #take(String)} make one-time tokens; {@link #put}, {@link #get} and
 * {@link #delete} keep values under names of your own. Values are text, at most 64 KB: keep JSON in them for more.
 */
public final class Ephemeral {
    static final Duration DEFAULT_KEPT = Duration.ofMinutes(10);
    private static final Duration LONGEST = Duration.ofDays(1);
    private static final int MAX_VALUE = 64 * 1024;
    private static final int MAX_NAME = 200;
    private static final String KIND = "ephemeral";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final BaobabSharedStore store;
    private final String name;
    private final Duration kept;
    private final String fixedScope;

    Ephemeral(BaobabSharedStore store, String name, Duration kept, String fixedScope) {
        this.store = store;
        this.name = name;
        this.kept = kept;
        this.fixedScope = fixedScope;
    }

    /** How long a value lasts after it was put (1 second to 1 day). */
    public Ephemeral keptFor(Duration time) {
        if (time == null || time.compareTo(Duration.ofSeconds(1)) < 0 || time.compareTo(LONGEST) > 0) {
            throw new BaobabValidationException("An ephemeral value is kept for 1 second to 1 day.");
        }
        return new Ephemeral(store, name, time, fixedScope);
    }

    /** One set for the whole site rather than one per workspace. */
    public Ephemeral siteWide() {
        return new Ephemeral(store, name, kept, SharedKeys.SITE);
    }

    /** The set of one workspace, for code that runs outside it, such as a sign-in page. */
    public Ephemeral inWorkspace(String workspace) {
        if (workspace == null || workspace.isBlank()) throw new BaobabValidationException("A workspace is required.");
        return new Ephemeral(store, name, kept, workspace);
    }

    /**
     * Keeps a value behind a new random token (256 bits, URL-safe) and returns the token. Only a hash of the token is
     * stored, so a copy of the store cannot be used to redeem it.
     */
    public String issue(String value) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        store.set(tokenKey(token), checkedValue(value), kept);
        return token;
    }

    /** The value behind a token, using the token up: a second take, here or on any server, finds nothing. */
    public Optional<String> take(String token) {
        if (token == null || token.isBlank() || token.length() > MAX_NAME) return Optional.empty();
        return Optional.ofNullable(store.getAndDelete(tokenKey(token.trim())));
    }

    /** The value behind a token, leaving it usable. */
    public Optional<String> peek(String token) {
        if (token == null || token.isBlank() || token.length() > MAX_NAME) return Optional.empty();
        return Optional.ofNullable(store.get(tokenKey(token.trim())));
    }

    /** Keeps a value under a name of your own, replacing what was there and starting its time again. */
    public void put(String key, String value) {
        store.set(namedKey(key), checkedValue(value), kept);
    }

    /** Keeps a value only when nothing is under that name; {@code true} if it was kept. */
    public boolean putIfAbsent(String key, String value) {
        return store.setIfAbsent(namedKey(key), checkedValue(value), kept);
    }

    public Optional<String> get(String key) {
        return Optional.ofNullable(store.get(namedKey(key)));
    }

    /** Reads a value and removes it in one step, so only one caller ever gets it. */
    public Optional<String> remove(String key) {
        return Optional.ofNullable(store.getAndDelete(namedKey(key)));
    }

    /** Removes a value only when it still equals {@code expected}, in one step; {@code true} if it was removed. */
    public boolean removeIfEquals(String key, String expected) {
        return expected != null && store.deleteIfEquals(namedKey(key), expected);
    }

    public void delete(String key) {
        store.delete(namedKey(key));
    }

    private String tokenKey(String token) {
        return SharedKeys.of(scope(), KIND, name, "token." + sha256(token));
    }

    private String namedKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_NAME || key.chars().anyMatch(c -> c < 0x21 || c == 0x7f)) {
            throw new BaobabValidationException("An ephemeral key is 1 to " + MAX_NAME + " characters without spaces.");
        }
        return SharedKeys.of(scope(), KIND, name, "named." + key);
    }

    private String scope() {
        return fixedScope != null ? fixedScope
                : TenantContext.current().map(TenantExecution::tenantId).orElse(SharedKeys.SITE);
    }

    private static String checkedValue(String value) {
        if (value == null) throw new BaobabValidationException("An ephemeral value is required.");
        if (value.getBytes(StandardCharsets.UTF_8).length > MAX_VALUE) {
            throw new BaobabValidationException("An ephemeral value is at most 64 KB.");
        }
        return value;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

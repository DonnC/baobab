package com.baobab.core.security;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;

import com.baobab.core.utils.BaobabTextUtils;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Consumer;
import org.springframework.beans.PropertyAccessorFactory;

/**
 * Encrypts and opens Secret field values with AES-256-GCM (Java's standard implementation).
 *
 * <p>A stored value is {@code bsec:v1:<keyId>:<base64(nonce|ciphertext)>}. It is bound to its workspace, document
 * type, record and field, so it opens nowhere else. Trusted server code reads a value with {@link #reveal}; nothing
 * else in Baobab returns it.</p>
 */
public final class BaobabSecrets {
    public static final String PREFIX = "bsec:v1:";
    private static final String STAGED_PREFIX = "bstg:v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final BaobabSecretKeys keys;
    private final Clock clock;
    private final Consumer<String> keyUsed;

    public BaobabSecrets(BaobabSecretKeys keys) {
        this(keys, Clock.systemUTC(), id -> { });
    }

    /** {@code keyUsed} receives a key id each time a stored value is encrypted with it, so the site can require it later. */
    public BaobabSecrets(BaobabSecretKeys keys, Clock clock, Consumer<String> keyUsed) {
        this.keys = Objects.requireNonNull(keys, "keys");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.keyUsed = Objects.requireNonNull(keyUsed, "keyUsed");
    }

    public static boolean isSealed(Object value) {
        return value instanceof String text && text.startsWith(PREFIX);
    }

    public static boolean isStaged(Object value) {
        return value instanceof String text && text.startsWith(STAGED_PREFIX);
    }

    /** Whether the site has a key, so Secret fields can be written. */
    public boolean available() {
        return keys.current().isPresent();
    }

    public String currentKeyId() {
        return requireKey().id();
    }

    public String seal(String plaintext, String tenant, String documentType, Object recordId, String field) {
        BaobabSecretKeys.Key key = requireKey();
        String sealed = encrypt(key, PREFIX, plaintext, bound(tenant, documentType, recordId, field));
        keyUsed.accept(key.id());
        return sealed;
    }

    public String reveal(String sealed, String tenant, String documentType, Object recordId, String field) {
        if (sealed == null) return null;
        if (!isSealed(sealed)) throw new BaobabValidationException("The value is not an encrypted secret");
        return decrypt(PREFIX, sealed, bound(tenant, documentType, recordId, field));
    }

    /**
     * The plain value of a Secret field on a saved record, for trusted server code such as an app service that must
     * use a stored credential. For a column of a table field pass {@code "table.column"} and the row's stored value.
     */
    public String reveal(BaobabDocument document, String field) {
        Object value;
        var wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
        String property = BaobabTextUtils.toCamelCase(field);
        value = wrapper.isReadableProperty(property) ? wrapper.getPropertyValue(property) : document.getData().get(field);
        if (value == null || (value instanceof String text && text.isEmpty())) return null;
        return reveal(value.toString(), document.getTenantId(), document.getResourceType(), document.getId(), field);
    }

    /**
     * Encrypts a value typed in a form so the browser keeps only this token until the record is saved. The token is
     * bound to the user, workspace, document type and field, and expires after {@code lifetime}.
     */
    public String stage(String plaintext, String tenant, String user, String documentType, String field, Duration lifetime) {
        long expires = clock.instant().plus(lifetime).getEpochSecond();
        return encrypt(requireKey(), STAGED_PREFIX, expires + ":" + plaintext, staged(tenant, user, documentType, field));
    }

    public String redeem(String token, String tenant, String user, String documentType, String field) {
        String opened;
        try {
            opened = decrypt(STAGED_PREFIX, token, staged(tenant, user, documentType, field));
        } catch (BaobabValidationException invalid) {
            throw new BaobabValidationException("The value typed for " + field + " could not be used. Type it again.");
        }
        int separator = opened.indexOf(':');
        long expires = Long.parseLong(opened.substring(0, separator));
        if (clock.instant().getEpochSecond() > expires) {
            throw new BaobabValidationException("The value typed for " + field + " expired before saving. Type it again.");
        }
        return opened.substring(separator + 1);
    }

    private String encrypt(BaobabSecretKeys.Key key, String prefix, String plaintext, String associated) {
        Objects.requireNonNull(plaintext, "plaintext");
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, key, nonce, associated);
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
            return prefix + key.id() + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(packed);
        } catch (GeneralSecurityException failure) {
            throw new BaobabConfigurationException("Secret encryption failed", failure);
        }
    }

    private String decrypt(String prefix, String value, String associated) {
        String body = value.startsWith(prefix) ? value.substring(prefix.length()) : null;
        int separator = body == null ? -1 : body.indexOf(':');
        if (separator <= 0) throw new BaobabValidationException("The value is not an encrypted secret");
        String keyId = body.substring(0, separator);
        BaobabSecretKeys.Key key = keys.find(keyId).orElseThrow(() -> new BaobabConfigurationException(
                "This secret was encrypted with key " + keyId + ", which this site does not have. Restore that key."));
        try {
            byte[] packed = Base64.getUrlDecoder().decode(body.substring(separator + 1));
            if (packed.length <= NONCE_BYTES) throw new BaobabValidationException("The value is not an encrypted secret");
            byte[] nonce = Arrays.copyOfRange(packed, 0, NONCE_BYTES);
            Cipher cipher = cipher(Cipher.DECRYPT_MODE, key, nonce, associated);
            return new String(cipher.doFinal(packed, NONCE_BYTES, packed.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (AEADBadTagException | IllegalArgumentException tampered) {
            throw new BaobabValidationException("The secret does not belong here or was changed");
        } catch (GeneralSecurityException failure) {
            throw new BaobabConfigurationException("Secret decryption failed", failure);
        }
    }

    private static Cipher cipher(int mode, BaobabSecretKeys.Key key, byte[] nonce, String associated) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key.material(), "AES"), new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(associated.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private BaobabSecretKeys.Key requireKey() {
        return keys.current().orElseThrow(() -> new BaobabConfigurationException(
                "Secret fields need a site key, which Baobab creates when it starts. Start the server, or set BAOBAB_SECRET_KEY."));
    }

    private static String bound(String tenant, String documentType, Object recordId, String field) {
        return String.join("\u001f", "record", text(tenant), text(documentType), text(recordId), text(field));
    }

    private static String staged(String tenant, String user, String documentType, String field) {
        return String.join("\u001f", "staged", text(tenant), text(user), text(documentType), text(field));
    }

    private static String text(Object value) {
        if (value == null || value.toString().isBlank()) throw new BaobabValidationException("A secret needs its full context");
        return value.toString();
    }
}

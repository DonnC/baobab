package com.baobab.server.sso;

import com.baobab.core.security.BaobabSecrets;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.jdbc.core.JdbcOperations;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * The keys that sign tokens, shared by every server and replaced every 90 days. The private half is encrypted with the
 * site key. A replaced key is still published for a day, or longer when tokens are set to live longer, so every token
 * it signed can still be checked.
 */
class SigningKeys implements JWKSource<SecurityContext> {

    private static final Duration LIFETIME = Duration.ofDays(90);
    private static final Duration KEPT_AT_LEAST = Duration.ofDays(1);
    /** Every server has read a new key by then, so none signs with one another does not publish yet. */
    private static final Duration SETTLING = Duration.ofMinutes(2);
    private static final Duration REREAD = Duration.ofMinutes(1);

    private final JdbcOperations jdbc;
    private final BaobabSecrets secrets;
    private final Clock clock;
    private volatile Loaded loaded = new Loaded(List.of(), 0);
    private final Duration keptAfterwards;

    SigningKeys(JdbcOperations jdbc, BaobabSecrets secrets, Clock clock) {
        this(jdbc, secrets, clock, KEPT_AT_LEAST);
    }

    SigningKeys(JdbcOperations jdbc, BaobabSecrets secrets, Clock clock, Duration keptAfterwards) {
        this.jdbc = jdbc;
        this.secrets = secrets;
        this.clock = clock;
        this.keptAfterwards = keptAfterwards;
    }

    /**
     * How long a replaced key stays published: at least a day, and longer than an access token lives (refresh tokens are
     * not signed, so they do not count).
     */
    static Duration keptAfterwards(SsoProperties settings) {
        Duration needed = settings.accessTokenLifetime().plusHours(1);
        return needed.compareTo(KEPT_AT_LEAST) > 0 ? needed : KEPT_AT_LEAST;
    }

    @Override
    public List<JWK> get(JWKSelector selector, SecurityContext context) {
        return selector.select(new JWKSet(keys().stream().map(key -> (JWK) key.jwk()).toList()));
    }

    /** The id of the key to sign with now. */
    String current() {
        long settled = clock.millis() - SETTLING.toMillis();
        List<Key> keys = keys();
        return keys.stream().filter(key -> key.createdAt() <= settled).reduce((older, newer) -> newer)
                .orElseGet(keys::getFirst).jwk().getKeyID();
    }

    /** Deletes keys that signed nothing still valid. */
    void removeOld() {
        jdbc.update("DELETE FROM baobab_signing_keys WHERE created_at < ?",
                clock.millis() - LIFETIME.plus(keptAfterwards).plus(SETTLING).toMillis());
    }

    private List<Key> keys() {
        Loaded known = loaded;
        if (known.readAt() + REREAD.toMillis() > clock.millis()) {
            return known.keys();
        }
        synchronized (this) {
            if (loaded != known) {
                return loaded.keys();
            }
            List<Key> keys = read();
            if (keys.isEmpty() || keys.getLast().createdAt() + LIFETIME.toMillis() < clock.millis()) {
                create();
                keys = read();
            }
            loaded = new Loaded(keys, clock.millis());
            return keys;
        }
    }

    /** Oldest first; the id settles the order of two servers' keys made in the same moment. */
    private List<Key> read() {
        return jdbc.query("SELECT id, sealed_key, created_at FROM baobab_signing_keys ORDER BY created_at, id", (row, index) -> {
            String id = row.getString("id");
            try {
                return new Key(RSAKey.parse(secrets.reveal(row.getString("sealed_key"), "system", "SigningKey", id, "key")),
                        row.getLong("created_at"));
            } catch (ParseException damaged) {
                throw new IllegalStateException("Signing key " + id + " is damaged", damaged);
            }
        });
    }

    private void create() {
        String id = UUID.randomUUID().toString();
        try {
            RSAKey key = new RSAKeyGenerator(2048).keyID(id).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).generate();
            jdbc.update("INSERT INTO baobab_signing_keys(id, sealed_key, created_at) VALUES (?, ?, ?)", id,
                    secrets.seal(key.toJSONString(), "system", "SigningKey", id, "key"), clock.millis());
        } catch (JOSEException impossible) {
            throw new IllegalStateException("A signing key could not be made", impossible);
        }
    }

    private record Key(RSAKey jwk, long createdAt) { }

    private record Loaded(List<Key> keys, long readAt) { }
}

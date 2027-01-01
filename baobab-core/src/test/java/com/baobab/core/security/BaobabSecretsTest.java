package com.baobab.core.security;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabSecretUtils;
import java.util.Base64;
import java.util.HashMap;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabSecretsTest {
    private static final BaobabSecretKeys.Key FIRST = key(1);
    private static final BaobabSecretKeys.Key SECOND = key(2);

    @Test
    void maskHidesStoredAndStagedValuesInsideAnyText() {
        String json = "{\"api_key\": \"bsec:v1:k1:QUJD+/=\", \"ref\": \"bstg:v1:abc.def\", \"name\": \"Mail\"}";
        assertThat(BaobabSecretUtils.maskText(json)).isEqualTo("{\"api_key\": \"[secret]\", \"ref\": \"[secret]\", \"name\": \"Mail\"}");
        assertThat(BaobabSecretUtils.maskText("plain text")).isEqualTo("plain text");
        assertThat(BaobabSecretUtils.maskText(null)).isNull();
    }

    @Test
    void valuesOpenOnlyWhereTheyWereSealed() {
        List<String> used = new ArrayList<>();
        BaobabSecrets secrets = new BaobabSecrets(keys(FIRST), Clock.systemUTC(), used::add);
        String sealed = secrets.seal("token-1", "acme", "Supplier", "r1", "api_key");

        assertThat(sealed).startsWith(BaobabSecrets.PREFIX + FIRST.id() + ":").doesNotContain("token-1");
        assertThat(secrets.seal("token-1", "acme", "Supplier", "r1", "api_key")).isNotEqualTo(sealed);
        assertThat(secrets.reveal(sealed, "acme", "Supplier", "r1", "api_key")).isEqualTo("token-1");
        assertThat(used).containsOnly(FIRST.id());

        for (String[] elsewhere : List.of(new String[] {"other", "Supplier", "r1", "api_key"},
                new String[] {"acme", "Customer", "r1", "api_key"}, new String[] {"acme", "Supplier", "r2", "api_key"},
                new String[] {"acme", "Supplier", "r1", "pin"})) {
            assertThatThrownBy(() -> secrets.reveal(sealed, elsewhere[0], elsewhere[1], elsewhere[2], elsewhere[3]))
                    .isInstanceOf(BaobabValidationException.class);
        }
        char[] changed = sealed.toCharArray();
        changed[changed.length - 2] = changed[changed.length - 2] == 'A' ? 'B' : 'A';
        assertThatThrownBy(() -> secrets.reveal(new String(changed), "acme", "Supplier", "r1", "api_key"))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void anOldKeyStillOpensWhatItSealed() {
        String sealed = new BaobabSecrets(keys(FIRST)).seal("v", "t", "D", "r", "f");
        BaobabSecrets rotated = new BaobabSecrets(keys(SECOND, FIRST));
        assertThat(rotated.reveal(sealed, "t", "D", "r", "f")).isEqualTo("v");
        assertThatThrownBy(() -> new BaobabSecrets(keys(SECOND)).reveal(sealed, "t", "D", "r", "f"))
                .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining(FIRST.id());
    }

    @Test
    void stagedValuesAreForOneUserFieldAndTime() {
        Instant now = Instant.parse("2026-12-08T10:00:00Z");
        BaobabSecrets staging = new BaobabSecrets(keys(FIRST), Clock.fixed(now, ZoneOffset.UTC), id -> { });
        String token = staging.stage("typed", "acme", "ann", "Supplier", "api_key", Duration.ofMinutes(15));

        assertThat(BaobabSecrets.isStaged(token)).isTrue();
        assertThat(BaobabSecrets.isSealed(token)).isFalse();
        assertThat(staging.redeem(token, "acme", "ann", "Supplier", "api_key")).isEqualTo("typed");
        assertThatThrownBy(() -> staging.redeem(token, "acme", "bob", "Supplier", "api_key")).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> staging.redeem(token, "acme", "ann", "Supplier", "pin")).isInstanceOf(BaobabValidationException.class);

        BaobabSecrets later = new BaobabSecrets(keys(FIRST), Clock.fixed(now.plus(Duration.ofMinutes(16)), ZoneOffset.UTC), id -> { });
        assertThatThrownBy(() -> later.redeem(token, "acme", "ann", "Supplier", "api_key"))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("expired");
    }

    @Test
    void withoutAKeyNothingIsWritten() {
        BaobabSecrets none = new BaobabSecrets(Optional::empty);
        assertThat(none.available()).isFalse();
        assertThatThrownBy(() -> none.seal("v", "t", "D", "r", "f"))
                .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("site key");
    }

    @Test
    void theKeyIdIsAFingerprintNotTheKey() {
        assertThat(FIRST.id()).hasSize(16).matches("[0-9a-f]+").isNotEqualTo(SECOND.id());
        assertThat(BaobabSecretKeys.Key.of(Base64.getDecoder().decode("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")).id())
                .isEqualTo("630dcd2966c43366");
    }

    private static BaobabSecretKeys.Key key(int fill) {
        byte[] material = new byte[32];
        Arrays.fill(material, (byte) fill);
        return BaobabSecretKeys.Key.of(material);
    }

    private static BaobabSecretKeys keys(BaobabSecretKeys.Key current, BaobabSecretKeys.Key... older) {
        Map<String, BaobabSecretKeys.Key> all = new HashMap<>();
        all.put(current.id(), current);
        for (BaobabSecretKeys.Key key : older) all.put(key.id(), key);
        return new BaobabSecretKeys() {
            @Override public Optional<Key> current() { return Optional.of(current); }
            @Override public Optional<Key> find(String id) { return Optional.ofNullable(all.get(id)); }
        };
    }
}

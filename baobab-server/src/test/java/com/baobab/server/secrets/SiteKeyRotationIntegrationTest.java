package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.security.BaobabKeyRotation;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.BaobabServerApplication;
import java.sql.Connection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rotating the site key: new values use the new key at once, stored ones move over, and the old key can then be retired. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.scheduling.enabled=false")
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SiteKeyRotationIntegrationTest {
    private static final Path KEYS;
    static {
        try { KEYS = Files.createTempDirectory("baobab-rotation").resolve("keys"); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    @DynamicPropertySource
    static void keyFolder(DynamicPropertyRegistry properties) {
        properties.add(SiteSecretKeys.DIRECTORY_PROPERTY, KEYS::toString);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private BResourceRegistry registry;
    @Autowired private BaobabSecrets secrets;
    @Autowired private SecretKeyRotation rotation;

    @Test
    void storedSecretsMoveToTheNewKeyAndTheOldKeyIsRetired() throws Exception {
        boolean postgres = jdbc.execute((Connection c) -> c.getMetaData().getDatabaseProductName()).toLowerCase().contains("postgres");
        String json = postgres ? "jsonb" : "clob";
        String common = "id uuid PRIMARY KEY, name varchar(140) NOT NULL, tenant_id varchar(140) NOT NULL, owner varchar(140),"
                + " created_at timestamp with time zone NOT NULL, modified_at timestamp with time zone NOT NULL, created_by varchar(140),"
                + " modified_by varchar(140), docstatus integer NOT NULL, version integer NOT NULL, additional_data " + json + " NOT NULL";
        jdbc.execute("CREATE TABLE tabKeyProbe (" + common + ", api_key TEXT)");
        jdbc.execute("CREATE TABLE tabKeyProbeRow (" + common + ", parent_id uuid, parenttype varchar(140), parentfield varchar(140), idx integer)");
        registry.register(new BResourceDefinition("KeyProbeRow", "Key Probe Row", "Test", null, true, "UUID", List.of(
                new BFieldDefinition("r-token", "token", "Token", BFieldType.SECRET, FieldStorage.JSONB, false, null, false, false))));
        registry.register(new BResourceDefinition("KeyProbe", "Key Probe", "Test", null, true, "UUID", true, List.of(
                new BFieldDefinition("k-key", "api_key", "API key", BFieldType.SECRET, FieldStorage.PHYSICAL, false, null, false, true),
                new BFieldDefinition("k-pin", "pin", "PIN", BFieldType.SECRET, FieldStorage.JSONB, false, null, false, false),
                new BFieldDefinition("k-rows", "rows", "Rows", BFieldType.TABLE, FieldStorage.JSONB, false, null, false, false, "KeyProbeRow"))));

        String oldKey = secrets.currentKeyId();
        UUID id = UUID.randomUUID(), row = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO tabKeyProbe VALUES (?, 'p', 'default', null, ?, ?, null, null, 0, 1, ?, ?)", id, now, now,
                BaobabJsonUtils.toJson(Map.of("pin", secrets.seal("4821", "default", "KeyProbe", id, "pin"))),
                secrets.seal("api-1", "default", "KeyProbe", id, "api_key"));
        jdbc.update("INSERT INTO tabKeyProbeRow VALUES (?, 'r', 'default', null, ?, ?, null, null, 0, 1, ?, ?, 'KeyProbe', 'rows', 1)", row, now, now,
                BaobabJsonUtils.toJson(Map.of("token", secrets.seal("row-1", "default", "KeyProbe", id, "rows.token"))), id);

        TenantExecution manager = new TenantExecution("default", BaobabSecurityService.ADMIN_EMAIL, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), false);
        TenantExecution clerk = new TenantExecution("default", "clerk@example.com", Set.of("Employee"), false);
        TenantContext.runAs(clerk, () -> assertThatThrownBy(rotation::rotate).isInstanceOf(BaobabPermissionDeniedException.class));

        String job = TenantContext.callAs(manager, rotation::rotate);
        String newKey = secrets.currentKeyId();
        assertThat(newKey).isNotEqualTo(oldKey);
        assertThat(Files.exists(KEYS.resolve(oldKey + ".key"))).isTrue();
        assertThat(secrets.seal("x", "default", "KeyProbe", id, "api_key")).startsWith(BaobabSecrets.PREFIX + newKey + ":");
        BaobabKeyRotation.Status before = TenantContext.callAs(manager, rotation::status);
        assertThat(before.currentKey()).isEqualTo(newKey);
        assertThat(before.keys()).anyMatch(key -> key.id().equals(oldKey) && key.inUse());

        Map<String, Object> result = rotation.resealAll(() -> { });
        assertThat(result.get("resealed")).isEqualTo(3);
        assertThat((Map<?, ?>) result.get("still_on_old_keys")).isEmpty();
        String apiKey = jdbc.queryForObject("SELECT api_key FROM tabKeyProbe WHERE id = ?", String.class, id);
        assertThat(apiKey).startsWith(BaobabSecrets.PREFIX + newKey + ":");
        assertThat(secrets.reveal(apiKey, "default", "KeyProbe", id, "api_key")).isEqualTo("api-1");
        String pin = (String) BaobabJsonUtils.toMap(BaobabJsonUtils.columnText(jdbc.queryForObject("SELECT additional_data FROM tabKeyProbe WHERE id = ?", Object.class, id))).get("pin");
        assertThat(secrets.reveal(pin, "default", "KeyProbe", id, "pin")).isEqualTo("4821");
        String token = (String) BaobabJsonUtils.toMap(BaobabJsonUtils.columnText(jdbc.queryForObject("SELECT additional_data FROM tabKeyProbeRow WHERE id = ?", Object.class, row))).get("token");
        assertThat(token).startsWith(BaobabSecrets.PREFIX + newKey + ":");
        assertThat(secrets.reveal(token, "default", "KeyProbe", id, "rows.token")).isEqualTo("row-1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_secret_key WHERE key_id = ?", Integer.class, oldKey)).isZero();
        assertThat(rotation.resealAll(() -> { }).get("resealed")).isEqualTo(0);

        // Retiring waits for the background pass; here it was run directly above.
        assertThatThrownBy(() -> TenantContext.callAs(manager, rotation::retire)).hasMessageContaining("still encrypting");
        jdbc.update("UPDATE tabBackgroundJob SET status = ? WHERE name = ?", BaobabConstants.JOB_STATUS_COMPLETED, job);
        List<String> retired = TenantContext.callAs(manager, rotation::retire);
        assertThat(retired).containsExactly(oldKey);
        assertThat(Files.exists(KEYS.resolve("retired").resolve(oldKey + ".key"))).isTrue();
        assertThat(Files.exists(KEYS.resolve(oldKey + ".key"))).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_secret_key_rotation WHERE to_key = ?", Integer.class, newKey)).isEqualTo(1);
    }
}

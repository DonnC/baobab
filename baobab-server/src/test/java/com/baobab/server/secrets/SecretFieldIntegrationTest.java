package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Secret fields are encrypted at rest, never returned, and replaced, kept or cleared only on purpose. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "BAOBAB_SECRET_KEY=" + SecretFieldIntegrationTest.KEY)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SecretFieldIntegrationTest {
    static final String KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private static final String TYPE = "SecretProbe";
    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BResourceRegistry registry;
    @Autowired private BaobabSecrets secrets;
    @Autowired private SecretBackfill backfill;
    @Autowired private SecretKeyCheck keyCheck;
    private static boolean postgres;
    @Autowired private DocumentService<BaobabDocument> documents;

    @BeforeEach
    void defineProbe() {
        if (registry.find(TYPE).isPresent()) return;
        postgres = jdbc.execute((Connection connection) -> connection.getMetaData().getDatabaseProductName())
                .toLowerCase(Locale.ROOT).contains("postgres");
        String json = postgres ? "jsonb" : "clob";
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabSecretProbe (id uuid PRIMARY KEY, name varchar(140) NOT NULL, tenant_id varchar(140) NOT NULL,"
                + " owner varchar(140), created_at timestamp with time zone NOT NULL, modified_at timestamp with time zone NOT NULL,"
                + " created_by varchar(140), modified_by varchar(140), docstatus integer NOT NULL, version integer NOT NULL,"
                + " additional_data " + json + " NOT NULL, label varchar(255), api_key TEXT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabSecretProbeRow (id uuid PRIMARY KEY, name varchar(140) NOT NULL, tenant_id varchar(140) NOT NULL,"
                + " owner varchar(140), created_at timestamp with time zone NOT NULL, modified_at timestamp with time zone NOT NULL,"
                + " created_by varchar(140), modified_by varchar(140), docstatus integer NOT NULL, version integer NOT NULL,"
                + " parent_id uuid, parenttype varchar(140), parentfield varchar(140), idx integer, additional_data " + json + " NOT NULL)");
        registry.register(new BResourceDefinition("SecretProbeRow", "Secret Probe Row", "Test", null, true, "UUID", List.of(
                new BFieldDefinition("row-label", "row_label", "Row label", BFieldType.DATA, FieldStorage.JSONB, false, null, false, false),
                new BFieldDefinition("row-token", "token", "Token", BFieldType.SECRET, FieldStorage.JSONB, false, null, false, false))));
        registry.register(new BResourceDefinition(TYPE, "Secret Probe", "Test", null, true, "UUID", true, List.of(
                new BFieldDefinition("f-label", "label", "Label", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, true),
                new BFieldDefinition("f-key", "api_key", "API key", BFieldType.SECRET, FieldStorage.PHYSICAL, false, null, false, true),
                new BFieldDefinition("f-pin", "pin", "PIN", BFieldType.SECRET, FieldStorage.JSONB, false, null, false, false),
                new BFieldDefinition("f-rows", "rows", "Rows", BFieldType.TABLE, FieldStorage.JSONB, false, null, false, false, "SecretProbeRow"))));
    }

    @Test
    void secretsAreEncryptedAtRestAndNeverReturned() throws Exception {
        String body = as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Supplier\",\"api_key\":\"plain-api-key-1\",\"pin\":\"4821\",\"rows\":[{\"row_label\":\"one\",\"token\":\"row-token-1\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.api_key.isSet").value(true))
                .andExpect(jsonPath("$.pin.isSet").value(true))
                .andExpect(jsonPath("$.rows[0].token.isSet").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("plain-api-key-1", "4821", "row-token-1", "bsec:");
        String id = JsonPath.read(body, "$.id");

        Map<String, Object> row = jdbc.queryForMap("SELECT api_key, CAST(additional_data AS varchar) AS data FROM tabSecretProbe WHERE id = ?", UUID.fromString(id));
        assertThat((String) row.get("api_key")).startsWith(BaobabSecrets.PREFIX);
        assertThat((String) row.get("data")).doesNotContain("4821", "row-token-1", "rows").contains(BaobabSecrets.PREFIX);
        assertThat(jdbc.queryForObject("SELECT CAST(additional_data AS varchar) FROM tabSecretProbeRow WHERE parent_id = ?", String.class,
                UUID.fromString(id))).doesNotContain("row-token-1").contains(BaobabSecrets.PREFIX);

        BaobabDocument stored = TenantContext.callAs(TenantContext.system(TENANT), () -> documents.getDocument(TYPE, id).orElseThrow());
        assertThat(secrets.reveal(stored, "api_key")).isEqualTo("plain-api-key-1");
        assertThat(secrets.reveal(stored, "pin")).isEqualTo("4821");

        as(get("/api/document/" + TYPE + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.api_key.isSet").value(true));
        String list = as(get("/api/document/" + TYPE)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain("plain-api-key-1", "bsec:");
        as(get("/api/document/" + TYPE + "?filters=" + URLEncoder.encode("[[\"api_key\",\"=\",\"x\"]]", StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest());
        as(get("/api/document/" + TYPE + "?order_by=api_key")).andExpect(status().isBadRequest());

        for (String history : jdbc.queryForList("SELECT CAST(additional_data AS varchar) FROM " + (postgres ? "\"tabVersion\"" : "tabVersion") + " WHERE CAST(additional_data AS varchar) LIKE ?",
                String.class, "%" + id + "%")) {
            assertThat(history).doesNotContain("plain-api-key-1", "4821", "bsec:");
        }
    }

    @Test
    void keepReplaceAndClearAreExplicit() throws Exception {
        String id = JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Keep\",\"api_key\":\"first-value\",\"rows\":[{\"row_label\":\"one\",\"token\":\"row-first\"}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String before = stored(id);
        String rowId = JsonPath.read(as(get("/api/document/" + TYPE + "/" + id)).andReturn().getResponse().getContentAsString(), "$.rows[0].id");

        as(put("/api/document/" + TYPE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Kept\",\"api_key\":{\"isSet\":true},\"rows\":[{\"id\":\"" + rowId + "\",\"row_label\":\"one\",\"token\":{\"isSet\":true}}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.api_key.isSet").value(true)).andExpect(jsonPath("$.rows[0].token.isSet").value(true));
        assertThat(stored(id)).isEqualTo(before);

        String ref = JsonPath.read(as(post("/api/secrets/stage").contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentType\":\"" + TYPE + "\",\"field\":\"api_key\",\"value\":\"second-value\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.ref");
        assertThat(ref).doesNotContain("second-value");
        as(put("/api/document/" + TYPE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"api_key\":{\"isSet\":true,\"ref\":\"" + ref + "\"}}")).andExpect(status().isOk());
        assertThat(reveal(id, "api_key")).isEqualTo("second-value");

        String pinRef = JsonPath.read(as(post("/api/secrets/stage").contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentType\":\"" + TYPE + "\",\"field\":\"pin\",\"value\":\"9999\"}")).andReturn().getResponse().getContentAsString(), "$.ref");
        as(put("/api/document/" + TYPE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"api_key\":{\"isSet\":true,\"ref\":\"" + pinRef + "\"}}")).andExpect(status().isBadRequest());
        as(put("/api/document/" + TYPE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"api_key\":\"" + stored(id) + "\"}")).andExpect(status().isBadRequest());
        as(post("/api/secrets/stage").contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentType\":\"" + TYPE + "\",\"field\":\"label\",\"value\":\"x\"}")).andExpect(status().isBadRequest());

        as(put("/api/document/" + TYPE + "/" + id).contentType(MediaType.APPLICATION_JSON).content("{\"api_key\":\"\"}"))
                .andExpect(status().isOk());
        assertThat(stored(id)).isNull();
    }

    @Test
    void historyOfATableMasksItsSecrets() throws Exception {
        String created = as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Rows\",\"rows\":[{\"row_label\":\"before\",\"token\":\"row-first\"}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id"), rowId = JsonPath.read(created, "$.rows[0].id");
        as(put("/api/document/" + TYPE + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rows\":[{\"id\":\"" + rowId + "\",\"row_label\":\"after\",\"token\":{\"isSet\":true}}]}")).andExpect(status().isOk());

        String history = as(get("/api/document/Version").param("filters", "[[\"ref_id\",\"=\",\"" + id + "\"]]"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(history).contains("before", "after", "row_label").doesNotContain("bsec:", "row-first");
    }

    @Test
    void backfillEncryptsPlainValuesAndWipesRetiredColumns() throws Exception {
        String id = JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Legacy\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        jdbc.execute("ALTER TABLE tabSecretProbe ADD COLUMN IF NOT EXISTS __del_1_api_key varchar(255)");
        jdbc.update("UPDATE tabSecretProbe SET __del_1_api_key = 'legacy-plain', api_key = NULL WHERE id = ?", UUID.fromString(id));
        jdbc.update("DELETE FROM baobab_secret_backfill WHERE document_type = ?", TYPE);

        backfill.run();

        assertThat(stored(id)).startsWith(BaobabSecrets.PREFIX);
        assertThat(reveal(id, "api_key")).isEqualTo("legacy-plain");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tabSecretProbe WHERE __del_1_api_key IS NOT NULL", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_secret_backfill WHERE document_type = ?", Integer.class, TYPE)).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_secret_key WHERE key_id = ?", Integer.class,
                BaobabSecretKeys.Key.of(Base64.getDecoder().decode(KEY)).id())).isOne();
    }

    @Test
    void startRefusesWhenTheDatabaseNeedsAKeyTheSiteLacks() {
        jdbc.update("INSERT INTO baobab_secret_key (key_id, first_used_at) VALUES ('0123456789abcdef', CURRENT_TIMESTAMP)");
        try {
            assertThatThrownBy(() -> keyCheck.run(null)).isInstanceOf(BaobabConfigurationException.class)
                    .hasMessageContaining("0123456789abcdef").hasMessageContaining("Restore the backup that holds it");
        } finally {
            jdbc.update("DELETE FROM baobab_secret_key WHERE key_id = '0123456789abcdef'");
        }
        keyCheck.run(null);
    }

    private String stored(String id) {
        return jdbc.queryForObject("SELECT api_key FROM tabSecretProbe WHERE id = ?", String.class, UUID.fromString(id));
    }

    private String reveal(String id, String field) {
        return secrets.reveal(stored(id), TENANT, TYPE, UUID.fromString(id), field);
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN));
    }
}

package com.baobab.server.api;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.generator.BaobabSchema;
import com.baobab.core.generator.SchemaDifference;
import com.baobab.core.generator.SchemaDifference.Kind;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import com.jayway.jsonpath.JsonPath;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The form builder's Unique and Index switches are enforced by saves and by indexes on the table. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabUniqueFieldIntegrationTest {

    private static final String ACTOR = "developer@baobab.local";
    private static final String TABLE = "tabBadgeCard";

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabSchema schema;

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
    }

    @Test
    void aUniqueFieldRefusesAnotherRecordsValueWithinTheTenant() throws Exception {
        design(true);
        clear();
        assertThat(indexes()).contains("fuq_badgecard_badge_code", "fidx_badgecard_holder");

        String first = create("tenant-alpha", "{\"badge_code\": \"A-1\", \"holder\": \"Rudo\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        create("tenant-alpha", "{\"badge_code\": \"A-1\", \"holder\": \"Tendai\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Badge Code must be unique")));

        // Another tenant has its own values, and blank is no value at all.
        create("default", "{\"badge_code\": \"A-1\"}").andExpect(status().isCreated());
        create("tenant-alpha", "{\"badge_code\": \"\"}").andExpect(status().isCreated());
        create("tenant-alpha", "{\"badge_code\": \"\"}").andExpect(status().isCreated());

        // A record keeps its own value when it is saved again.
        String name = JsonPath.read(first, "$.name");
        as("tenant-alpha", put("/api/document/BadgeCard/{name}", name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"badge_code\": \"A-1\", \"holder\": \"Rudo M.\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void turningUniqueOffDropsTheIndexAndExistingDuplicatesHoldTheIndexBack() throws Exception {
        design(false);
        clear();
        assertThat(indexes()).doesNotContain("fuq_badgecard_badge_code");
        create("tenant-alpha", "{\"badge_code\": \"B-7\"}").andExpect(status().isCreated());
        create("tenant-alpha", "{\"badge_code\": \"B-7\"}").andExpect(status().isCreated());

        // The duplicates stay; the index waits for them to be fixed, but new duplicates are refused.
        design(true);
        assertThat(indexes()).doesNotContain("fuq_badgecard_badge_code");
        create("tenant-alpha", "{\"badge_code\": \"B-7\"}").andExpect(status().isBadRequest());
        as("tenant-alpha", get("/api/system/schema").param("document", "BadgeCard")).andExpect(status().isOk())
                .andExpect(jsonPath("$.checked").value(1))
                .andExpect(jsonPath("$.differences.length()").value(1))
                .andExpect(jsonPath("$.differences[0].field").value("badge_code"))
                .andExpect(jsonPath("$.differences[0].kind").value("UNIQUE_WAITING"));

        clear();
        design(true);
        assertThat(indexes()).contains("fuq_badgecard_badge_code");
        assertThat(schema.differences("BadgeCard")).isEmpty();

        design(false);
        assertThat(indexes()).doesNotContain("fuq_badgecard_badge_code");
    }

    @Test
    void aChangedDatabaseIsComparedWithItsDefinitions() throws Exception {
        design(true);
        clear();
        // A database that only Baobab touched matches, whatever its documents.
        assertThat(schema.differences()).filteredOn(SchemaDifference::needsAction).filteredOn(found -> found.document() != null).isEmpty();

        jdbc.execute("DROP INDEX fidx_badgecard_holder");
        jdbc.execute("ALTER TABLE " + table(TABLE) + " DROP COLUMN holder");
        jdbc.execute("ALTER TABLE " + table(TABLE) + " ADD COLUMN extra integer");
        jdbc.execute("ALTER TABLE " + table(TABLE) + " ADD COLUMN __del_1_old integer");
        jdbc.execute("DROP INDEX fuq_badgecard_badge_code");
        jdbc.execute("CREATE TABLE " + table("tabForgotten") + " (id integer)");
        try {
            assertThat(schema.differences("BadgeCard")).extracting(SchemaDifference::field, SchemaDifference::kind).containsExactlyInAnyOrder(
                    tuple("holder", Kind.MISSING_COLUMN), tuple("extra", Kind.UNKNOWN_COLUMN),
                    tuple("badge_code", Kind.MISSING_INDEX), tuple("__del_1_old", Kind.KEPT_COLUMN));
            assertThat(schema.differences()).filteredOn(found -> found.document() == null)
                    .extracting(found -> found.table().toLowerCase(Locale.ROOT)).contains("tabforgotten").doesNotContain("tabnamingsequence");
            mvc.perform(get("/api/system/schema").header("X-Baobab-Tenant", "tenant-alpha").header("X-Baobab-Actor", "nobody@baobab.local"))
                    .andExpect(status().is4xxClientError());
        } finally {
            jdbc.execute("DROP TABLE " + table("tabForgotten"));
            jdbc.execute("ALTER TABLE " + table(TABLE) + " DROP COLUMN extra");
            jdbc.execute("ALTER TABLE " + table(TABLE) + " DROP COLUMN __del_1_old");
            jdbc.execute("ALTER TABLE " + table(TABLE) + " ADD COLUMN holder varchar(255)");
            jdbc.execute("CREATE INDEX fidx_badgecard_holder ON " + table(TABLE) + " (tenant_id, holder)");
            jdbc.execute("CREATE UNIQUE INDEX fuq_badgecard_badge_code ON " + table(TABLE) + " (tenant_id, badge_code)");
        }
        assertThat(schema.differences("BadgeCard")).isEmpty();
    }

    @Test
    void noTwoIndexesCoverTheSameColumns() {
        for (String name : List.of("User", "WorkflowStepPool")) {
            var columns = getIndexColumns(table("tab" + name).replace("\"", "")).values().stream()
                    .map(IndexColumns::columns).toList();
            assertThat(columns).as(name).isNotEmpty().doesNotHaveDuplicates();
        }
    }

    /** One index's columns, in order and lower case, and whether it is unique. */
    private record IndexColumns(List<String> columns, boolean unique) {}

    /** Each plain index on the table by lower-case name; expression and partial indexes are left out. */
    private Map<String, IndexColumns> getIndexColumns(String tableName) {
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            Map<String, TreeMap<Integer, String>> columns = new HashMap<>();
            Map<String, Boolean> unique = new HashMap<>();
            Set<String> expressions = new HashSet<>();
            for (String candidate : List.of(tableName, tableName.toUpperCase(Locale.ROOT))) {
                try (ResultSet resultSet = metaData.getIndexInfo(null, null, candidate, false, true)) {
                    while (resultSet.next()) {
                        String name = resultSet.getString("INDEX_NAME");
                        if (name == null) continue;
                        name = name.toLowerCase(Locale.ROOT);
                        String column = resultSet.getString("COLUMN_NAME");
                        String filter = null;
                        try { filter = resultSet.getString("FILTER_CONDITION"); } catch (SQLException none) { /* not reported */ }
                        // A partial index covers only some rows, so it cannot stand in for a field index either.
                        if (column == null || column.contains("(") || (filter != null && !filter.isBlank())) {
                            expressions.add(name);
                            continue;
                        }
                        columns.computeIfAbsent(name, key -> new TreeMap<>())
                                .put(resultSet.getInt("ORDINAL_POSITION"), column.replace("\"", "").toLowerCase(Locale.ROOT));
                        unique.put(name, !resultSet.getBoolean("NON_UNIQUE"));
                    }
                }
                if (!columns.isEmpty() || !expressions.isEmpty()) break;
            }
            Map<String, IndexColumns> result = new HashMap<>();
            columns.forEach((name, ordered) -> {
                if (!expressions.contains(name)) result.put(name, new IndexColumns(List.copyOf(ordered.values()), unique.get(name)));
            });
            return result;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String table(String name) {
        BaobabSqlDialect dialect = jdbc.execute((ConnectionCallback<BaobabSqlDialect>) connection ->
                BaobabSqlDialect.fromShortName(connection.getMetaData().getDatabaseProductName()));
        return dialect.tableName(name);
    }

    private void clear() {
        jdbc.update("DELETE FROM " + table(TABLE));
    }

    private ResultActions create(String tenant, String body) throws Exception {
        return as(tenant, post("/api/document/BadgeCard").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions as(String tenant, MockHttpServletRequestBuilder request) throws Exception {
        // The new document's role permissions exist where it was designed; elsewhere the administrator acts.
        String actor = "tenant-alpha".equals(tenant) ? ACTOR : BaobabSecurityService.ADMIN_EMAIL;
        return mvc.perform(request.header("X-Baobab-Tenant", tenant).header("X-Baobab-Actor", actor));
    }

    private Set<String> indexes() throws Exception {
        Set<String> names = new HashSet<>();
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            for (String table : new String[]{TABLE, TABLE.toUpperCase(Locale.ROOT)}) {
                try (ResultSet result = connection.getMetaData().getIndexInfo(null, null, table, false, true)) {
                    while (result.next()) {
                        if (result.getString("INDEX_NAME") != null) {
                            names.add(result.getString("INDEX_NAME").toLowerCase(Locale.ROOT));
                        }
                    }
                }
            }
        }
        return names;
    }

    private void design(boolean unique) throws Exception {
        as("tenant-alpha", put("/api/core/document/BadgeCard/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "vant_schema": {
                    "name": "BadgeCard", "module": "testapp", "description": "Badge Card",
                    "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "main_column", "fields": [
                      { "id": "badge_code", "fieldname": "badge_code", "label": "Badge Code", "fieldtype": "Data", "unique": %1$s },
                      { "id": "holder", "fieldname": "holder", "label": "Holder", "fieldtype": "Data", "indexed": true }
                    ] }] }]
                  },
                  "extracted_schema": {
                    "document_type": "BadgeCard", "resource_label": "Badge Card", "module": "testapp",
                    "table_name": "%2$s", "tenant_scoped": true, "track_changes": false, "is_child_table": false,
                    "fields": [
                      { "field_id": "badge_code", "fieldname": "badge_code", "label": "Badge Code", "fieldtype": "Data",
                        "required": false, "indexed": false, "in_list_view": true, "unique": %1$s, "virtual": false },
                      { "field_id": "holder", "fieldname": "holder", "label": "Holder", "fieldtype": "Data",
                        "required": false, "indexed": true, "in_list_view": true, "unique": false, "virtual": false }
                    ]
                  }
                }
                """.formatted(unique, TABLE)))
                .andExpect(status().isOk());
    }
}

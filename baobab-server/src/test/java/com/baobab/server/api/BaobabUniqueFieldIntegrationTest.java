package com.baobab.server.api;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import com.jayway.jsonpath.JsonPath;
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
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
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
                .andExpect(jsonPath("$.message", containsString("Badge Code must be unique")));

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

        clear();
        design(true);
        assertThat(indexes()).contains("fuq_badgecard_badge_code");

        design(false);
        assertThat(indexes()).doesNotContain("fuq_badgecard_badge_code");
    }

    private void clear() {
        BaobabSqlDialect dialect = jdbc.execute((ConnectionCallback<BaobabSqlDialect>) connection ->
                BaobabSqlDialect.fromShortName(connection.getMetaData().getDatabaseProductName()));
        jdbc.update("DELETE FROM " + dialect.tableName(TABLE));
    }

    private ResultActions create(String tenant, String body) throws Exception {
        return as(tenant, post("/api/document/BadgeCard").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions as(String tenant, MockHttpServletRequestBuilder request) throws Exception {
        // The new document's role permissions exist where it was designed; elsewhere the administrator acts.
        String actor = "tenant-alpha".equals(tenant) ? ACTOR : com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL;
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

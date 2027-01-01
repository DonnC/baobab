package com.baobab.server.api;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A single document type has one record per workspace, named after the type, read with its defaults until saved. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabSingleDocumentIntegrationTest {

    private static final String ACTOR = "developer@baobab.local";
    private static final String TENANT = "tenant-alpha";
    private static final String TABLE = "tabShopSettings";

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabDB database;
    @Autowired private BResourceRegistry registry;
    @Autowired private GenericDocumentService documents;
    @Autowired private BaobabCaches cache;

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
        // The tests change rows with SQL, which the document cache does not see.
        TenantContext.runAs(TenantContext.system(TENANT),
                () -> cache.workspace(BaobabConstants.CacheRegions.DOCUMENTS).clear());
    }

    @Test
    void readsDefaultsUntilTheFirstSaveCreatesTheOneRecord() throws Exception {
        design(true, false).andExpect(status().isOk());
        jdbc.update("DELETE FROM " + TABLE);

        as(get("/api/document/ShopSettings/ShopSettings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("ShopSettings"))
                .andExpect(jsonPath("$.shop_name").value("My shop"));
        assertThat(rows()).isZero();

        as(put("/api/document/ShopSettings/ShopSettings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"shop_name\": \"Corner shop\", \"name\": \"Other\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("ShopSettings"));
        String saved = as(get("/api/document/ShopSettings/ShopSettings")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(saved, "$.shop_name")).isEqualTo("Corner shop");
        assertThat((Object) JsonPath.read(saved, "$.id")).isNotNull();

        as(put("/api/document/ShopSettings/ShopSettings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"open_days\": 6}"))
                .andExpect(status().isOk());
        assertThat(rows()).isEqualTo(1);

        as(post("/api/document/ShopSettings").contentType(MediaType.APPLICATION_JSON).content("{\"shop_name\": \"Two\"}"))
                .andExpect(status().isConflict());
        as(delete("/api/document/ShopSettings/ShopSettings"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("cannot be deleted")));
        assertThat(rows()).isEqualTo(1);

        // What Baobab.single("ShopSettings") returns; the static facade follows whichever test context started last.
        Object fromCode = TenantContext.callAs(TenantContext.system(TENANT),
                () -> documents.getSingle("ShopSettings").fieldValue("shop_name"));
        assertThat(fromCode).isEqualTo("Corner shop");
    }

    @Test
    void becomingSingleKeepsTheOneRecordAndRefusesSeveral() throws Exception {
        design(false, false).andExpect(status().isOk());
        jdbc.update("DELETE FROM " + TABLE);
        as(post("/api/document/ShopSettings").contentType(MediaType.APPLICATION_JSON).content("{\"shop_name\": \"A\"}"))
                .andExpect(status().isCreated());
        as(post("/api/document/ShopSettings").contentType(MediaType.APPLICATION_JSON).content("{\"shop_name\": \"B\"}"))
                .andExpect(status().isCreated());

        design(true, false)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("at most one record")));
        assertThat(registry.getRequired("ShopSettings").single()).isFalse();

        jdbc.update("DELETE FROM " + TABLE + " WHERE shop_name = 'B'");
        design(true, false).andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT name FROM " + TABLE, String.class)).containsExactly("ShopSettings");
        as(get("/api/document/ShopSettings/ShopSettings")).andExpect(jsonPath("$.shop_name").value("A"));

        design(false, false).andExpect(status().isOk());
    }

    @Test
    void aChildTableCannotBeSingle() throws Exception {
        design(true, true)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("child table")));
    }

    @Test
    void anExistingSettingsRecordIsRenamedAfterItsType() {
        String type = BaobabConstants.Resources.AI_SETTINGS;
        jdbc.update("DELETE FROM tabAiSettings WHERE tenant_id = ?", TENANT);
        jdbc.update("INSERT INTO tabAiSettings (id, name, tenant_id, owner, created_by, modified_by, created_at, modified_at,"
                + " docstatus, version, additional_data) VALUES (RANDOM_UUID(), 'AI Settings', ?, 'admin', 'admin', 'admin',"
                + " NOW(), NOW(), 0, 1, '{}')",
                TENANT);
        database.adoptSingleRecord(registry.getRequired(type));
        assertThat(jdbc.queryForList("SELECT name FROM tabAiSettings WHERE tenant_id = ?", String.class, TENANT))
                .isEqualTo(List.of(type));
        jdbc.update("DELETE FROM tabAiSettings WHERE tenant_id = ?", TENANT);
    }

    private int rows() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE + " WHERE tenant_id = ?", Integer.class, TENANT);
        return count == null ? 0 : count;
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR));
    }

    private ResultActions design(boolean single, boolean child) throws Exception {
        return as(put("/api/core/document/ShopSettings/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "vant_schema": {
                    "name": "ShopSettings", "module": "testapp", "description": "Shop Settings", "is_child_table": %2$s,
                    "metadata": { "single": %1$s },
                    "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "main_column", "fields": [
                      { "id": "shop_name", "fieldname": "shop_name", "label": "Shop Name", "fieldtype": "Data", "default": "My shop" },
                      { "id": "open_days", "fieldname": "open_days", "label": "Open Days", "fieldtype": "Int" }
                    ] }] }]
                  },
                  "extracted_schema": {
                    "document_type": "ShopSettings", "resource_label": "Shop Settings", "module": "testapp",
                    "table_name": "%3$s", "tenant_scoped": true, "track_changes": true, "is_child_table": %2$s,
                    "single": %1$s,
                    "fields": [
                      { "field_id": "shop_name", "fieldname": "shop_name", "label": "Shop Name", "fieldtype": "Data",
                        "required": false, "indexed": false, "in_list_view": true, "unique": false, "virtual": false,
                        "default_value": "My shop" },
                      { "field_id": "open_days", "fieldname": "open_days", "label": "Open Days", "fieldtype": "Int",
                        "required": false, "indexed": false, "in_list_view": true, "unique": false, "virtual": false }
                    ]
                  }
                }
                """.formatted(single, child, TABLE)));
    }
}

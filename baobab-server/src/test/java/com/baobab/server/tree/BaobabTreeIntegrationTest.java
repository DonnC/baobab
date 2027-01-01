package com.baobab.server.tree;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.tree.TreePaths;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import com.jayway.jsonpath.JsonPath;
import java.util.HashMap;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;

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

/** A document type marked as a tree keeps paths and levels, enforces the tree rules and answers tree reads. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabTreeIntegrationTest {

    private static final String ACTOR = "developer@baobab.local";
    private static final String TENANT = "tenant-alpha";
    private static final String TABLE = "tabTreeUnit";

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TreePaths treePaths;
    @Autowired private BResourceRegistry registry;

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
        design();
        jdbc.update("DELETE FROM " + table());
    }

    @Test
    void recordsKeepTheirPathAndLevelAndMoveWithTheirBranch() throws Exception {
        String bank = create("Bank", null, true);
        String north = create("North", bank, true);
        String harare = create("Harare", north, false);
        String south = create("South", bank, true);

        assertThat(place(harare)).isEqualTo(Map.of("path", "/" + bank + "/" + north + "/", "depth", 2));

        // Moving North under South moves Harare with it.
        update("North", "{\"parent_unit\": \"" + south + "\"}").andExpect(status().isOk());
        assertThat(place(north)).isEqualTo(Map.of("path", "/" + bank + "/" + south + "/", "depth", 2));
        assertThat(place(harare)).isEqualTo(Map.of("path", "/" + bank + "/" + south + "/" + north + "/", "depth", 3));

        // Everything under South, with the ordinary list API.
        String under = list("[[\"name\", \"descendant of\", \"South\"]]");
        assertThat(JsonPath.<List<String>>read(under, "$[*].name")).containsExactlyInAnyOrder("North", "Harare");
        String withSelf = list("[[\"name\", \"descendant of or self\", \"South\"]]");
        assertThat(JsonPath.<List<String>>read(withSelf, "$[*].name")).containsExactlyInAnyOrder("South", "North", "Harare");
        String tops = list("[[\"parent_unit\", \"is\", \"not set\"]]");
        assertThat(JsonPath.<List<String>>read(tops, "$[*].name")).containsExactly("Bank");

        as(get("/api/core/document/TreeUnit/tree/ancestors").param("name", "Harare"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name").value(Matchers.contains("Bank", "South", "North")));
        as(get("/api/core/document/TreeUnit/tree/child-counts").param("ids", bank + "," + north + "," + harare))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['" + bank + "']").value(1))
                .andExpect(jsonPath("$['" + north + "']").value(1))
                .andExpect(jsonPath("$['" + harare + "']").doesNotExist());
    }

    @Test
    void theTreeRulesHoldOnEverySave() throws Exception {
        String bank = create("Bank", null, true);
        String north = create("North", bank, true);
        String harare = create("Harare", north, false);

        update("Bank", "{\"parent_unit\": \"" + harare + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("is under it")));
        update("North", "{\"parent_unit\": \"" + north + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("cannot sit under itself")));
        createBody("{\"unit_name\": \"Desk\", \"parent_unit\": \"" + harare + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Harare is not a group")));
        update("North", "{\"is_group\": false}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("must stay a group")));
        as(delete("/api/document/TreeUnit/{name}", "North"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("has 1 record under it")));
        as(delete("/api/document/TreeUnit/{name}", "Harare")).andExpect(status().is2xxSuccessful());
        as(delete("/api/document/TreeUnit/{name}", "North")).andExpect(status().is2xxSuccessful());
    }

    @Test
    void recordsSavedBeforeTheTypeWasATreeArePlaced() throws Exception {
        String bank = create("Bank", null, true);
        String north = create("North", bank, true);
        jdbc.update("UPDATE " + table() + " SET tree_path = NULL, tree_depth = NULL");
        // Reads never fill: a record not placed yet is simply not found under anything.
        assertThat(JsonPath.<List<String>>read(list("[[\"name\", \"descendant of\", \"Bank\"]]"), "$[*].name")).isEmpty();
        // Rebuilding fills every record in the background.
        as(post("/api/core/document/TreeUnit/tree/rebuild")).andExpect(status().isOk());
        for (int wait = 0; wait < 100 && place(north).get("path") == null; wait++) Thread.sleep(50);
        assertThat(place(north)).isEqualTo(Map.of("path", "/" + bank + "/", "depth", 1));
        assertThat(JsonPath.<List<String>>read(list("[[\"name\", \"descendant of\", \"Bank\"]]"), "$[*].name")).containsExactly("North");
    }

    @Test
    void recordsUnderAHiddenParentAreFoundInOneQueryHoweverManyThereAre() throws Exception {
        String bank = create("Bank", null, true);
        for (int i = 0; i < 230; i++) create("Branch " + String.format("%03d", i), bank, false);
        String other = create("Other", null, true);
        create("Lone", other, false);
        // Someone who reads every branch but not Bank or Other: the 230 branches and Lone come back as top records.
        String readable = "SELECT id FROM " + table() + " WHERE unit_name NOT IN ('Bank', 'Other')";
        var definition = registry.getRequired("TreeUnit");
        List<UUID> first = treePaths.underHidden(definition, readable, List.of(), "name", 200);
        assertThat(first).hasSize(200);
        assertThat(treePaths.underHidden(definition, readable, List.of(), "name", 500)).hasSize(231);
        // Counts stop at 101, and the paths of many records come back together.
        assertThat(treePaths.childCounts(definition, List.of(UUID.fromString(bank)), null, List.of()))
                .containsEntry(UUID.fromString(bank), 101L);
        String paths = as(post("/api/core/document/TreeUnit/tree/paths").contentType(MediaType.APPLICATION_JSON)
                .content("[\"Branch 001\", \"Lone\", \"Bank\"]")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(paths, "$['Branch 001'][*].name")).containsExactly("Bank");
        assertThat(JsonPath.<List<String>>read(paths, "$['Lone'][*].name")).containsExactly("Other");
        assertThat(JsonPath.<List<Object>>read(paths, "$['Bank']")).isEmpty();
    }

    @Test
    void aLinkLimitedToRecordsThatAreNotGroupsRefusesAGroup() throws Exception {
        String bank = create("Bank", null, true);
        create("Harare", bank, false);
        update("Harare", "{\"home_unit\": \"Bank\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Home Unit: only Tree Unit records where Is Group is not ticked can be chosen."));
        create("Mutare", bank, false);
        update("Harare", "{\"home_unit\": \"Mutare\"}").andExpect(status().isOk());
        // A value saved before the limit tightened is not checked again while it stays the same.
        update("Mutare", "{\"is_group\": true}").andExpect(status().isOk());
        update("Harare", "{\"unit_name\": \"Harare\", \"home_unit\": \"Mutare\"}").andExpect(status().isOk());
    }

    @Test
    void aLinkToATreeFindsRecordsLinkedAnywhereUnderARecord() throws Exception {
        String bank = create("Bank", null, true);
        String north = create("North", bank, true);
        create("Harare", north, false);
        create("Gweru", bank, false);
        create("Other", null, true);
        create("Desk A", null, false);
        update("Desk A", "{\"home_unit\": \"Harare\"}").andExpect(status().isOk());
        create("Desk B", null, false);
        update("Desk B", "{\"home_unit\": \"Gweru\"}").andExpect(status().isOk());
        assertThat(JsonPath.<List<String>>read(list("[[\"home_unit\", \"descendant of\", \"North\"]]"), "$[*].name")).containsExactly("Desk A");
        assertThat(JsonPath.<List<String>>read(list("[[\"home_unit\", \"descendant of\", \"Bank\"]]"), "$[*].name"))
                .containsExactlyInAnyOrder("Desk A", "Desk B");
        assertThat(JsonPath.<List<String>>read(list("[[\"home_unit\", \"descendant of or self\", \"Gweru\"]]"), "$[*].name")).containsExactly("Desk B");
        assertThat(JsonPath.<List<String>>read(list("[[\"home_unit\", \"descendant of\", \"Other\"]]"), "$[*].name")).isEmpty();
    }

    private Map<String, Object> place(String id) {
        return jdbc.queryForObject("SELECT tree_path, tree_depth FROM " + table() + " WHERE id = ?",
                (rs, row) -> { Map<String, Object> place = new HashMap<>(); place.put("path", rs.getString(1));
                    place.put("depth", rs.getObject(2) == null ? null : rs.getInt(2)); return place; }, UUID.fromString(id));
    }

    private String create(String name, String parent, boolean group) throws Exception {
        String body = "{\"unit_name\": \"" + name + "\", \"is_group\": " + group
                + (parent == null ? "" : ", \"parent_unit\": \"" + parent + "\"") + "}";
        String created = createBody(body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(created, "$.id");
    }

    private ResultActions createBody(String body) throws Exception {
        return as(post("/api/document/TreeUnit").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions update(String name, String body) throws Exception {
        return as(put("/api/document/TreeUnit/{name}", name).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String list(String filters) throws Exception {
        return as(get("/api/document/TreeUnit").param("filters", filters).param("limit", "50"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR));
    }

    private String table() {
        return BaobabSqlDialect.H2.tableName(TABLE);
    }

    private void design() throws Exception {
        as(put("/api/core/document/TreeUnit/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "vant_schema": {
                    "name": "TreeUnit", "module": "testapp", "description": "Tree Unit",
                    "metadata": { "autoname": "field:unit_name", "tree": { "parent_field": "parent_unit", "group_field": "is_group" } },
                    "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "main_column", "fields": [
                      { "id": "unit_name", "fieldname": "unit_name", "label": "Unit Name", "fieldtype": "Data" },
                      { "id": "parent_unit", "fieldname": "parent_unit", "label": "Parent Unit", "fieldtype": "Link", "options": "TreeUnit" },
                      { "id": "is_group", "fieldname": "is_group", "label": "Is Group", "fieldtype": "Check" },
                      { "id": "home_unit", "fieldname": "home_unit", "label": "Home Unit", "fieldtype": "Link", "options": "TreeUnit",
                        "link_config": { "data_source": "baobab://document/TreeUnit", "filters": { "is_group": 0 } } }
                    ] }] }]
                  },
                  "extracted_schema": {
                    "document_type": "TreeUnit", "resource_label": "Tree Unit", "module": "testapp",
                    "table_name": "%s", "tenant_scoped": true, "track_changes": false, "is_child_table": false,
                    "autoname": "field:unit_name",
                    "tree": { "parent_field": "parent_unit", "group_field": "is_group" },
                    "fields": [
                      { "field_id": "unit_name", "fieldname": "unit_name", "label": "Unit Name", "fieldtype": "Data",
                        "required": true, "indexed": false, "in_list_view": true, "unique": false, "virtual": false },
                      { "field_id": "parent_unit", "fieldname": "parent_unit", "label": "Parent Unit", "fieldtype": "Link",
                        "options": "TreeUnit", "required": false, "indexed": false, "in_list_view": true, "unique": false, "virtual": false },
                      { "field_id": "is_group", "fieldname": "is_group", "label": "Is Group", "fieldtype": "Check",
                        "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false },
                      { "field_id": "home_unit", "fieldname": "home_unit", "label": "Home Unit", "fieldtype": "Link",
                        "options": "TreeUnit", "required": false, "indexed": false, "in_list_view": false, "unique": false, "virtual": false }
                    ]
                  }
                }
                """.formatted(TABLE)))
                .andExpect(status().isOk());
    }
}

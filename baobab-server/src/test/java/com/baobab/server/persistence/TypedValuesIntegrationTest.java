package com.baobab.server.persistence;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Values sent as text for typed columns (a date) are stored as that type, on every database. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TypedValuesIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private com.baobab.core.generator.BaobabMigrationService migrations;
    @Autowired private com.baobab.core.metadata.BResourceRegistry registry;

    @Test
    void everyTableHasItsListIndexAndRowsHaveTheirRecordIndex() {
        assertThat(migrations.getExistingIndexes(registry.getRequired("Task").tableName())).contains("bidx_task_recent");
        if (migrations.trigramAvailable()) {
            assertThat(migrations.getExistingIndexes(registry.getRequired("Task").tableName())).contains("bidx_task_search_name", "bidx_task_search_subject");
        }
        String rowType = registry.listAll().stream().filter(d -> registry.isTableRows(d.resourceName()))
                .map(d -> d.resourceName()).findFirst().orElseThrow();
        assertThat(migrations.getExistingIndexes(registry.getRequired(rowType).tableName()))
                .contains("bidx_" + rowType.toLowerCase() + "_parent");
    }

    @Test
    void aDateSentAsTextIsSavedAndFilteredAsADate() throws Exception {
        String name = JsonPath.read(send(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"Dated\",\"due_date\":\"2026-12-31\"}"), 201), "$.name");
        send(put("/api/document/Task/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"due_date\":\"2027-01-15\"}"), 200);
        assertThat((String) JsonPath.read(send(get("/api/document/Task/" + name), 200), "$.due_date")).isEqualTo("2027-01-15");
        String found = send(get("/api/document/Task").param("filters", "[[\"due_date\",\">=\",\"2027-01-01\"],[\"subject\",\"=\",\"Dated\"]]"), 200);
        assertThat(found).contains(name);
        // A narrowed list gives the calendar date, not a midnight timestamp shifted by the server's time zone.
        String narrowed = send(get("/api/document/Task").param("fields", "name,due_date")
                .param("filters", "[[\"name\",\"=\",\"" + name + "\"]]"), 200);
        assertThat((String) JsonPath.read(narrowed, "$[0].due_date")).isEqualTo("2027-01-15");
        send(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"subject\":\"Bad\",\"due_date\":\"next week\"}"), 400);
    }

    @Test
    void aLinkPickerFindsAMatchPastTheFirstPage() throws Exception {
        String wanted = JsonPath.read(send(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"Zebra crossing repaint\"}"), 201), "$.name");
        for (int i = 0; i < 5; i++) {
            send(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"subject\":\"Filler " + i + "\"}"), 201);
        }
        String found = send(get("/api/core/document/Task/options").param("q", "zebra").param("limit", "2"), 200);
        assertThat(found).contains(wanted).doesNotContain("Filler");
    }

    @Test
    void searchMatchesDropdownsByTheirWordingAndOnlyReadsIndexedText() throws Exception {
        String blocked = JsonPath.read(send(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"Quokka audit\",\"status\":\"Blocked\"}"), 201), "$.name");
        // "lock" is in the Blocked option, not in any subject: found through the dropdown as an exact match.
        String found = send(get("/api/document/Task").param("search", "lock").param("fields", "name,status").param("limit", "500"), 200);
        assertThat(found).contains(blocked);
        assertThat(com.baobab.core.metadata.BaobabSearchFields.of(registry.getRequired("Task")))
                .startsWith("name").contains("subject").doesNotContain("status", "priority", "due_date", "project");
        String picker = send(get("/api/core/document/Task/options").param("q", "quokka"), 200);
        assertThat(picker).contains(blocked);
    }

    private String send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, int expected) throws Exception {
        request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN);
        return mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }
}

package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Saving a table never erases row values a field policy hid from the person saving it. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(UnseenRowValuesIntegrationTest.HideRowNotes.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UnseenRowValuesIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private DocumentService<BaobabDocument> documents;

    @TestConfiguration
    static class HideRowNotes {
        /** While true the policy hides nothing, so a test can store values a saver will later not see. */
        static volatile boolean seeding;
        @Bean
        BaobabFieldPolicy hideSubTaskNotes() {
            return new BaobabFieldPolicy() {
                @Override
                @SuppressWarnings("unchecked")
                public void beforeResponse(String documentType, Map<String, Object> document) {
                    if (!seeding && "Task".equals(documentType) && document.get("sub_task_items") instanceof List<?> rows) {
                        // Whole rows titled HIDDEN are not shown, and nobody sees notes.
                        rows.removeIf(row -> row instanceof Map<?, ?> cells && String.valueOf(cells.get("title")).startsWith("HIDDEN"));
                        rows.forEach(row -> { if (row instanceof Map<?, ?> cells) ((Map<String, Object>) cells).remove("notes"); });
                        // Rows titled MASKED show their status masked rather than left out.
                        rows.forEach(row -> { if (row instanceof Map<?, ?> cells && String.valueOf(cells.get("title")).startsWith("MASKED"))
                            ((Map<String, Object>) cells).put("status", "***"); });
                    }
                }
            };
        }
    }

    @Test
    void savingRowsBackKeepsWhatThePolicyHid() throws Exception {
        HideRowNotes.seeding = true;
        String created = mvc.perform(post("/api/document/Task").header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Rows\",\"sub_task_items\":[{\"title\":\"One\",\"status\":\"Todo\",\"notes\":\"KEEP-ME\"}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        HideRowNotes.seeding = false;
        String name = JsonPath.read(created, "$.name");
        String shown = mvc.perform(get("/api/document/Task/" + name).header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> rows = JsonPath.read(shown, "$.sub_task_items");
        assertThat(rows).singleElement().satisfies(row -> assertThat(row).doesNotContainKey("notes"));
        rows.get(0).put("status", "Done");

        mvc.perform(put("/api/document/Task/" + name).header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(BaobabJsonUtils.toJson(Map.of("sub_task_items", rows))))
                .andExpect(status().isOk());

        Map<String, Object> stored = TenantContext.callAs(TenantContext.system("default"),
                () -> documents.toDocumentMap("Task", documents.getDocument("Task", name).orElseThrow()));
        assertThat((List<Map<String, Object>>) stored.get("sub_task_items")).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("notes", "KEEP-ME").containsEntry("status", "Done"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void hiddenRowsStayHiddenCellsCannotBeSetAndIdsAreChecked() throws Exception {
        HideRowNotes.seeding = true;
        String name = JsonPath.read(send(post("/api/document/Task"), "{\"subject\":\"Rules\",\"sub_task_items\":["
                + "{\"title\":\"Seen\",\"status\":\"Todo\",\"notes\":\"N1\"},{\"title\":\"HIDDEN fraud flag\",\"status\":\"Todo\",\"notes\":\"N2\"}]}", 201), "$.name");
        HideRowNotes.seeding = false;
        List<Map<String, Object>> shown = JsonPath.read(send(get("/api/document/Task/" + name), null, 200), "$.sub_task_items");
        assertThat(shown).hasSize(1);
        String seenId = String.valueOf(shown.get(0).get("id"));

        // An unchanged save keeps the hidden row; a new row cannot carry a hidden note; an id from elsewhere starts a new row.
        String other = JsonPath.read(send(post("/api/document/Task"), "{\"subject\":\"Other\",\"sub_task_items\":[{\"title\":\"X\",\"status\":\"Todo\"}]}", 201), "$.name");
        String foreignId = String.valueOf(((List<Map<String, Object>>) JsonPath.read(send(get("/api/document/Task/" + other), null, 200), "$.sub_task_items")).get(0).get("id"));
        send(put("/api/document/Task/" + name), BaobabJsonUtils.toJson(Map.of("sub_task_items", List.of(
                shown.get(0), Map.of("title", "New", "status", "Todo", "notes", "PLANTED"), Map.of("id", foreignId, "title", "Borrowed", "status", "Todo")))), 200);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) stored(name).get("sub_task_items");
        assertThat(rows).extracting(row -> row.get("title")).containsExactlyInAnyOrder("Seen", "HIDDEN fraud flag", "New", "Borrowed");
        assertThat(rows).filteredOn(row -> "HIDDEN fraud flag".equals(row.get("title"))).singleElement().satisfies(row -> assertThat(row).containsEntry("notes", "N2"));
        assertThat(rows).filteredOn(row -> "Seen".equals(row.get("title"))).singleElement().satisfies(row -> assertThat(row).containsEntry("notes", "N1"));
        assertThat(rows).filteredOn(row -> "New".equals(row.get("title"))).singleElement().satisfies(row -> assertThat(row.get("notes")).isNull());
        assertThat(rows).filteredOn(row -> "Borrowed".equals(row.get("title"))).singleElement().satisfies(row -> assertThat(row.get("id")).isNotEqualTo(foreignId));

        // Leaving out a row whose notes the saver cannot see (as rows sent without ids do) is refused.
        String withoutIds = send(put("/api/document/Task/" + name), "{\"sub_task_items\":[{\"title\":\"Seen\",\"status\":\"Todo\"}]}", 400);
        assertThat(withoutIds).contains("holds values you cannot see");

        // Clearing the table would erase those notes too, so it is refused; rows hidden as a whole are never touched.
        send(put("/api/document/Task/" + name), "{\"sub_task_items\": null}", 400);
        assertThat((List<Map<String, Object>>) stored(name).get("sub_task_items")).extracting(row -> row.get("title"))
                .contains("Seen", "HIDDEN fraud flag");
        // A new record cannot set hidden cells either.
        String fresh = JsonPath.read(send(post("/api/document/Task"), "{\"subject\":\"Fresh\",\"sub_task_items\":[{\"title\":\"R\",\"status\":\"Todo\",\"notes\":\"PLANTED\"}]}", 201), "$.name");
        assertThat((List<Map<String, Object>>) stored(fresh).get("sub_task_items")).singleElement().satisfies(row -> assertThat(row.get("notes")).isNull());

        // One id twice is refused.
        send(put("/api/document/Task/" + name), BaobabJsonUtils.toJson(Map.of("sub_task_items", List.of(
                Map.of("id", "dup", "title", "A", "status", "Todo"), Map.of("id", "dup", "title", "B", "status", "Todo")))), 400);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRowWithAMaskedValueCannotBeRemovedBySomeoneWhoSeesItMasked() throws Exception {
        HideRowNotes.seeding = true;
        String name = JsonPath.read(send(post("/api/document/Task"), "{\"subject\":\"Masked\",\"sub_task_items\":["
                + "{\"title\":\"MASKED row\",\"status\":\"Done\"},{\"title\":\"Plain\",\"status\":\"Todo\"}]}", 201), "$.name");
        HideRowNotes.seeding = false;
        send(put("/api/document/Task/" + name), "{\"sub_task_items\":[{\"title\":\"Plain\",\"status\":\"Todo\"}]}", 400);
        send(put("/api/document/Task/" + name), "{\"sub_task_items\":null}", 400);
        assertThat((List<Map<String, Object>>) stored(name).get("sub_task_items")).extracting(row -> row.get("status")).contains("Done");
    }

    private String send(MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
        request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }

    private Map<String, Object> stored(String name) {
        return TenantContext.callAs(TenantContext.system("default"), () -> documents.toDocumentMap("Task", documents.getDocument("Task", name).orElseThrow()));
    }
}

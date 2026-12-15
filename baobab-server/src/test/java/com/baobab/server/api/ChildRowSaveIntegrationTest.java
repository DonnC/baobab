package com.baobab.server.api;

import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Saving a record writes the rows of its tables that changed, and leaves the others exactly as they were. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChildRowSaveIntegrationTest {
    private static final String ROWS = "sub_task_items";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabDB db;
    @Autowired private ObjectMapper mapper;

    private Map<String, Object> task;

    @BeforeEach
    void taskWithThreeRows() throws Exception {
        String user = jdbc.queryForObject("SELECT CAST(id AS VARCHAR(36)) FROM " + table("User") + " WHERE email = ? AND tenant_id = 'default'", String.class,
                BaobabSecurityService.ADMIN_EMAIL);
        List<Map<String, Object>> rows = List.of(
                Map.of("title", "First", "status", "Todo", "due_date", "2026-12-20", "notes", "Kept in additional data", "assigned_to", user),
                Map.of("title", "Second", "status", "Todo"),
                Map.of("title", "Third", "status", "Done", "notes", ""));
        task = send(post("/api/document/Task"), Map.of("subject", "Rows " + UUID.randomUUID(), ROWS, rows));
        task = load();
    }

    @Test
    void aParentOnlySaveLeavesEveryRowAlone() throws Exception {
        Map<String, Map<String, Object>> before = stored();

        task.put("subject", "Only the parent");
        Map<String, Object> saved = save();

        assertThat(stored()).isEqualTo(before);
        assertThat(rows(saved)).extracting(row -> row.get("modified_at")).containsExactlyElementsOf(
                rows(load()).stream().map(row -> row.get("modified_at")).toList());
        assertThat(lastChange()).contains("Only the parent").doesNotContain(ROWS);
    }

    @Test
    void theShapeDeskSendsBackCountsAsUnchanged() throws Exception {
        Map<String, Map<String, Object>> before = stored();
        List<Map<String, Object>> plain = new ArrayList<>();
        for (Map<String, Object> row : rows(task)) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (String field : List.of("id", "title", "status", "due_date", "notes", "assigned_to")) values.put(field, row.get(field));
            plain.add(values);
        }
        task.put(ROWS, plain);
        save();
        assertThat(stored()).isEqualTo(before);
    }

    @Test
    void onlyTheChangedRowIsWritten() throws Exception {
        Map<String, Map<String, Object>> before = stored();
        rows(task).get(1).put("notes", "Now with a note");
        save();

        Map<String, Map<String, Object>> after = stored();
        assertThat(after.get("First")).isEqualTo(before.get("First"));
        assertThat(after.get("Third")).isEqualTo(before.get("Third"));
        assertThat(after.get("Second").get("modified_at")).isNotEqualTo(before.get("Second").get("modified_at"));
        assertThat(after.get("Second").get("created_at")).isEqualTo(before.get("Second").get("created_at"));
        assertThat(version(after, "Second")).isEqualTo(version(before, "Second") + 1);
        assertThat(rows(load()).get(1)).containsEntry("notes", "Now with a note");
        assertThat(lastChange()).contains(ROWS, "old", "Now with a note");
    }

    @Test
    void clearingAValueIsAChange() throws Exception {
        rows(task).get(0).put("due_date", null);
        rows(task).get(0).put("notes", null);
        save();
        assertThat(rows(load()).get(0).get("due_date")).isNull();
        assertThat(rows(load()).get(0).get("notes")).isNull();
    }

    @Test
    void addingAndRemovingRowsTouchesNoOthers() throws Exception {
        Map<String, Map<String, Object>> before = stored();
        rows(task).remove(2);
        rows(task).add(new LinkedHashMap<>(Map.of("title", "Fourth", "status", "Todo")));
        save();

        Map<String, Map<String, Object>> after = stored();
        assertThat(after).containsOnlyKeys("First", "Second", "Fourth");
        assertThat(after.get("First")).isEqualTo(before.get("First"));
        assertThat(after.get("Second")).isEqualTo(before.get("Second"));
    }

    @Test
    void rowsThatMoveKeepTheirNewOrder() throws Exception {
        Map<String, Map<String, Object>> before = stored();
        List<Map<String, Object>> rows = rows(task);
        rows.add(1, rows.remove(2));
        save();
        assertThat(rows(load())).extracting(row -> row.get("title")).containsExactly("First", "Third", "Second");
        assertThat(stored().get("First")).isEqualTo(before.get("First"));
    }

    private Map<String, Map<String, Object>> stored() {
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        jdbc.queryForList("SELECT title, idx, created_at, modified_at, modified_by, version FROM " + table("SubTaskItem")
                + " WHERE parent_id = ? ORDER BY idx", UUID.fromString((String) task.get("id")))
                .forEach(row -> {
                    Map<String, Object> values = new LinkedHashMap<>();
                    row.forEach((name, value) -> values.put(name.toLowerCase(), value));
                    rows.put((String) values.get("title"), values);
                });
        return rows;
    }

    private static long version(Map<String, Map<String, Object>> rows, String title) {
        return rows.get(title).get("version") instanceof Number number ? number.longValue() : 0;
    }

    /** The newest history entry of the task. */
    private String lastChange() throws Exception {
        return mvc.perform(as(get("/api/document/Version").param("limit", "1")
                        .param("filters", "[[\"ref_type\",\"=\",\"Task\"],[\"ref_id\",\"=\",\"" + task.get("id") + "\"]]")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private String table(String type) {
        return db.table(type);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> document) {
        return (List<Map<String, Object>>) document.get(ROWS);
    }

    private Map<String, Object> load() throws Exception {
        return read(mvc.perform(as(get("/api/document/Task/" + task.get("name")))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private Map<String, Object> save() throws Exception {
        return send(put("/api/document/Task/" + task.get("name")), task);
    }

    private Map<String, Object> send(MockHttpServletRequestBuilder request, Map<String, Object> body) throws Exception {
        return read(mvc.perform(as(request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> read(String json) throws Exception {
        return mapper.readValue(json, LinkedHashMap.class);
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request) {
        return request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", BaobabSecurityService.ADMIN_EMAIL);
    }
}

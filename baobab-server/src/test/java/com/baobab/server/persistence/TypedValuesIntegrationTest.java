package com.baobab.server.persistence;

import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BaobabSearchFields;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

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
    @Autowired protected BaobabMigrationService migrations;
    @Autowired private BResourceRegistry registry;
    @Autowired protected DataSource dataSource;

    @Test
    void everyTableHasItsListIndexAndRowsHaveTheirRecordIndex() {
        // Status is already indexed, so its dropdown search uses that index and gets no second one.
        assertThat(migrations.getExistingIndexes(registry.getRequired("Task").tableName())).contains("bidx_task_recent", "fidx_task_status")
                .doesNotContain("bidx_task_sel_status");
        if (migrations.trigramAvailable()) {
            assertThat(migrations.getExistingIndexes(registry.getRequired("Task").tableName())).contains("bidx_task_search_name", "bidx_task_search_subject");
            // A user's display name is kept in extra data and still has its search index.
            assertThat(migrations.getExistingIndexes(registry.getRequired("User").tableName())).contains("bidx_user_search_display_name");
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
        assertThat(BaobabSearchFields.of(registry.getRequired("Task")))
                .startsWith("name").contains("subject").doesNotContain("status", "priority", "due_date", "project");
        String picker = send(get("/api/core/document/Task/options").param("q", "quokka"), 200);
        assertThat(picker).contains(blocked);
        // Words match on their own, so a first and last name kept in separate columns are found together.
        String last = "Ndlovu" + Long.toString(System.nanoTime(), 36);
        String email = "wombat." + last.toLowerCase() + "@example.org";
        send(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"first_name\":\"Wombat\",\"last_name\":\"" + last + "\"}"), 201);
        assertThat(send(get("/api/core/document/User/options").param("q", "wombat " + last), 200)).contains(email);
        assertThat(send(get("/api/core/document/User/options").param("q", "wombat zzz"), 200)).doesNotContain(email);
        // A display name kept in extra data is found too.
        String other = "Pangolin" + Long.toString(System.nanoTime(), 36);
        String otherEmail = other.toLowerCase() + "@example.org";
        send(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + otherEmail + "\",\"first_name\":\"Ann\",\"display_name\":\"" + other + " Moyo\"}"), 201);
        assertThat(send(get("/api/document/User").param("search", other.toLowerCase()).param("fields", "name"), 200)).contains(otherEmail);
        assertThat(BaobabSearchFields.of(registry.getRequired("User")))
                .containsExactlyInAnyOrder("name", "display_name", "first_name", "last_name");
    }

    @Test
    void aMigrationLockLeftByAKilledStartIsReleasedButAFreshOneIsKept() {
        var jdbc = new JdbcTemplate(dataSource);
        try {
            jdbc.update("UPDATE databasechangeloglock SET locked = TRUE, lockedby = 'gone', lockgranted = ?",
                    Timestamp.valueOf(LocalDateTime.now().minusHours(15)));
            migrations.releaseStaleLock(30);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM databasechangeloglock WHERE locked = TRUE", Integer.class)).isZero();
            // Taken a minute ago (H2 is one local process, so its stamps are local time): kept.
            jdbc.update("UPDATE databasechangeloglock SET locked = TRUE, lockedby = 'busy', lockgranted = ?",
                    Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)));
            migrations.releaseStaleLock(30);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM databasechangeloglock WHERE locked = TRUE", Integer.class)).isOne();
        } finally {
            jdbc.update("UPDATE databasechangeloglock SET locked = FALSE, lockedby = NULL, lockgranted = NULL");
        }
    }

    private String send(MockHttpServletRequestBuilder request, int expected) throws Exception {
        request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN);
        return mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }
}

package com.baobab.server.mention;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.mention.Mention;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who a mention tells, whom and what one can mention, and that a mention never opens or reveals a record. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MentionIntegrationTest.Scopes.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MentionIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String COMMENTS = "\"has_read\": true, \"has_create\": true, \"has_write\": true";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabDB db;
    @Autowired private ObjectMapper mapper;

    private String suffix;
    private Map<String, String> task;
    private Map<String, String> secret;
    private Map<String, String> author;
    private Map<String, String> reader;
    private Map<String, String> outsider;

    /** Only administrators see tasks named Secret. Uses Baobab.user(), as app scopes may. */
    @TestConfiguration
    static class Scopes {
        @Bean
        BaobabRecordScope secretTasks() {
            return type -> "Task".equals(type) && !ADMIN.equals(Baobab.user().getUserEmail())
                    ? List.of(new FilterCriterion("subject", SqlFilterOperator.NE, "Secret")) : List.of();
        }
    }

    @BeforeEach
    void people() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        task = created("Task", Map.of("subject", "Open"));
        secret = created("Task", Map.of("subject", "Secret"));
        String readers = role("Reader");
        grant(readers, "Task", "\"has_read\": true");
        grant(readers, "Comment", COMMENTS);
        author = user("author", readers);
        reader = user("reader", readers);
        outsider = user("outsider", role("Outsider"));
    }

    @Test
    void onlyPeopleWhoCanOpenTheRecordAreTold() throws Exception {
        comment(task, "Please look " + mention(reader) + " and " + mention(outsider) + " and " + mention(author), author).andExpect(status().isCreated());

        assertThat(notices(reader, 1)).singleElement().satisfies(notice -> {
            assertThat(notice.get("title")).asString().contains("mentioned you on " + task.get("name"));
            assertThat(notice.get("action_url")).asString().endsWith("/" + task.get("name") + "?panel=comments");
        });
        assertThat(notices(outsider, 0)).isEmpty();
        assertThat(notices(author, 0)).isEmpty();
    }

    @Test
    void aMentionOnARecordOutsideTheirScopeTellsNobody() throws Exception {
        comment(secret, mention(reader), Map.of("email", ADMIN)).andExpect(status().isCreated());
        Thread.sleep(500);
        assertThat(notices(reader, 0)).isEmpty();
    }

    @Test
    void editingTellsOnlyThoseNewlyMentioned() throws Exception {
        String second = role("Second");
        grant(second, "Task", "\"has_read\": true");
        Map<String, String> late = user("late", second);
        String saved = comment(task, "First " + mention(reader), author).andReturn().getResponse().getContentAsString();
        notices(reader, 1);

        as(put("/api/document/Comment/" + JsonPath.read(saved, "$.name")).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("content", "Edited " + mention(reader) + mention(late)))), author).andExpect(status().isOk());

        assertThat(notices(late, 1)).hasSize(1);
        assertThat(notices(reader, 1)).hasSize(1);
    }

    @Test
    void theTextKeepsPeopleUnderTheirRealNameAndRefusesWhatTheAuthorCannotOpen() throws Exception {
        comment(task, new Mention("User", reader.get("id"), "The Boss") + " see " + new Mention("Task", task.get("id"), "this task"), author)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.content").value(containsString("|" + reader.get("label") + "]")))
                .andExpect(jsonPath("$.content").value(containsString("|this task]")));

        String hidden = comment(task, "" + new Mention("Task", secret.get("id"), "X"), author).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        String missing = comment(task, "" + new Mention("Task", UUID.randomUUID().toString(), "X"), author).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(hidden, "$.message")).isEqualTo(JsonPath.<String>read(missing, "$.message"));
        comment(task, "" + new Mention("Nothing", UUID.randomUUID().toString(), "X"), author).andExpect(status().isBadRequest());
        comment(task, "" + Mention.user(UUID.randomUUID().toString(), "Ghost"), author).andExpect(status().isBadRequest());
    }

    @Test
    void thePickerMarksThoseWhoCannotOpenItAndNeedsTheRightToComment() throws Exception {
        as(get("/api/mentions/Task/" + task.get("name") + "/people").param("q", suffix), author).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.email=='" + reader.get("email") + "')].canOpen").value(true))
                .andExpect(jsonPath("$[?(@.email=='" + outsider.get("email") + "')].canOpen").value(false));
        as(get("/api/mentions/Task/" + secret.get("name") + "/people"), author).andExpect(status().isNotFound());
        as(get("/api/mentions/Task/" + task.get("name") + "/people"), outsider).andExpect(status().isForbidden());
    }

    @Test
    void appCodeCommentsAndMentionsInItsOwnTexts() throws Exception {
        TenantContext.callAs(new TenantExecution("default", author.get("email"), Set.of(), false), () -> {
            var record = Baobab.get("Task", task.get("name")).orElseThrow();
            assertThat(Baobab.mentions().people(record, suffix, 10)).hasSize(2);
            var saved = Baobab.mentions().comment(record, "From code " + mention(reader));
            assertThat(saved.fieldValue("comment_by")).isEqualTo(author.get("email"));

            assertThatThrownBy(() -> Baobab.mentions().check(null, "" + new Mention("Task", secret.get("id"), "X")))
                    .isInstanceOf(BaobabValidationException.class);
            String note = Baobab.mentions().check(null, "Note for " + mention(reader) + mention(outsider));
            assertThat(Baobab.mentions().tell(record, null, note)).containsExactly(reader.get("email"));
            assertThat(Baobab.mentions().tell(record, note, note + "!")).isEmpty();
            return null;
        });
        assertThat(notices(reader, 2)).hasSize(2);
    }

    private static String mention(Map<String, String> user) {
        return Mention.user(user.get("id"), user.get("label")).toString();
    }

    /** Mentions in someone's inbox; delivery follows the commit, so wait for as many as are expected. */
    private List<Map<String, Object>> notices(Map<String, String> user, int expected) throws InterruptedException {
        List<Map<String, Object>> found = List.of();
        for (int attempt = 0; attempt < 50; attempt++) {
            found = jdbc.queryForList("SELECT title, action_url FROM " + db.table("UserNotification") + " WHERE owner = ? AND title LIKE '%mentioned%'", user.get("email"));
            if (found.size() >= expected) break;
            Thread.sleep(100);
        }
        return found;
    }

    private ResultActions comment(Map<String, String> record, String text, Map<String, String> actor) throws Exception {
        return as(post("/api/document/Comment").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("comment_type", "Comment",
                "reference_type", "Task", "reference_id", record.get("id"), "comment_by", actor.get("email"), "content", text))), actor);
    }

    private Map<String, String> created(String type, Map<String, Object> values) throws Exception {
        String body = as(post("/api/document/" + type).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(values)), Map.of("email", ADMIN))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return Map.of("id", JsonPath.read(body, "$.id"), "name", JsonPath.read(body, "$.name"));
    }

    private String role(String label) throws Exception {
        return created("Role", Map.of("role_name", label + " " + suffix)).get("id");
    }

    private void grant(String role, String type, String rights) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"" + type + "\", " + rights + "}"), Map.of("email", ADMIN)).andExpect(status().isCreated());
    }

    private Map<String, String> user(String label, String role) throws Exception {
        String email = label + "-" + suffix + "@example.org", name = label + " Person " + suffix;
        return Map.of("id", created("User", Map.of("email", email, "first_name", label, "display_name", name, "primary_role", role)).get("id"),
                "email", email, "label", name);
    }

    private ResultActions as(MockHttpServletRequestBuilder request, Map<String, String> actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor.get("email")));
    }
}

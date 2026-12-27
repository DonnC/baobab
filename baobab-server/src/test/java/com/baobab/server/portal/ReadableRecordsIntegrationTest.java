package com.baobab.server.portal;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An app's own SQL through {@code Baobab.readable} shows what REST and Desk would, and no more. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ReadableRecordsIntegrationTest.Rules.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReadableRecordsIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;

    private String clerk, mask;
    private Created openProject, closedProject, mine, other;
    private String suffix;

    /** A clerk works on tasks and projects named Mine; a mask user sees no status or due date and no subject text. */
    @TestConfiguration
    static class Rules {
        @Bean
        BaobabRecordScope mineOnly() {
            return new BaobabRecordScope() {
                @Override public List<FilterCriterion> conditions(String type) {
                    if (!user().startsWith("clerk")) return List.of();
                    return "Task".equals(type) ? List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "Mine%"))
                            : "Project".equals(type) ? List.of(new FilterCriterion("project_name", SqlFilterOperator.LIKE, "Mine%")) : List.of();
                }
                @Override public boolean shareable(String type) { return true; }
            };
        }

        @Bean
        BaobabFieldPolicy masked() {
            return new BaobabFieldPolicy() {
                @Override public void beforeResponse(String type, Map<String, Object> document) {
                    if (!"Task".equals(type) || !user().startsWith("mask")) return;
                    document.remove("status");
                    document.remove("due_date");
                    document.replace("subject", "Hidden");
                }
                @Override public Set<String> hiddenFields(String type) {
                    return "Task".equals(type) && user().startsWith("mask") ? Set.of("status", "due_date") : Set.of();
                }
            };
        }

        private static String user() {
            return TenantContext.current().map(TenantExecution::userId).orElse("");
        }
    }

    @BeforeEach
    void records() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        String role = create("Role", "{\"role_name\": \"Portal reader " + suffix + "\"}").id;
        for (String type : List.of("Task", "Project")) {
            create("RolePermission", "{\"role\": \"" + role + "\", \"document_type\": \"" + type + "\", \"has_read\": true}");
        }
        clerk = user("clerk-" + suffix, role);
        mask = user("mask-" + suffix, role);
        openProject = create("Project", "{\"project_name\": \"Mine " + suffix + "\", \"status\": \"Planning\"}");
        closedProject = create("Project", "{\"project_name\": \"Closed " + suffix + "\", \"status\": \"Planning\"}");
        mine = create("Task", task("Mine in closed " + suffix, "Blocked", closedProject));
        create("Task", task("Mine in open " + suffix, "Done", openProject));
        other = create("Task", task("Other " + suffix, "Blocked", openProject));
    }

    @Test
    void listsAndTotalsStayWithinTheUsersScope() throws Exception {
        as(search(suffix), ADMIN).andExpect(jsonPath("$.total").value(3));
        as(search(suffix), clerk).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[*].subject", contains("Mine in closed " + suffix, "Mine in open " + suffix)));
        as(search(other.name), clerk).andExpect(jsonPath("$.total").value(0));
        long tasks = total("Task"), projects = total("Project");
        as(get("/api/testapp/totals"), clerk).andExpect(jsonPath("$.tasks").value(tasks)).andExpect(jsonPath("$.projects").value(projects));
    }

    @Test
    void aSharedTaskAppears() throws Exception {
        TenantContext.callAs(new TenantExecution("default", ADMIN, Set.of(), false), () -> {
            Baobab.sharing().share(Baobab.get("Task", other.name).orElseThrow(), RecordGrant.user(clerk));
            return null;
        });
        as(search(suffix), clerk).andExpect(jsonPath("$.items[*].name", hasItem(other.name))).andExpect(jsonPath("$.total").value(3));
    }

    @Test
    void hiddenFieldsAreNamedAndNotShown() throws Exception {
        as(search(mine.name), mask).andExpect(jsonPath("$.items[0].subject").value("Hidden"))
                .andExpect(jsonPath("$.items[0].status").doesNotExist());
        Set<String> hidden = TenantContext.callAs(new TenantExecution("default", mask, Set.of(), false),
                () -> Baobab.readable("Task").hiddenFields());
        assertThat(hidden).contains("status", "due_date");
    }

    @Test
    void readableRefusesATypeTheUserCannotRead() {
        assertThatThrownBy(() -> TenantContext.callAs(new TenantExecution("default", clerk, Set.of(), false), () -> Baobab.readable("Role")))
                .isInstanceOf(BaobabPermissionDeniedException.class);
        Map<UUID, Map<String, Object>> loaded = TenantContext.callAs(new TenantExecution("default", clerk, Set.of(), false),
                () -> Baobab.readable("Task").load(List.of(UUID.fromString(other.id), UUID.fromString(mine.id))));
        assertThat(loaded).containsOnlyKeys(UUID.fromString(mine.id));
    }

    @Test
    void queriesKeepToTheUsersRecordsLinksAndFields() {
        TenantExecution asClerk = new TenantExecution("default", clerk, Set.of(), false);
        List<Map<String, Object>> rows = TenantContext.callAs(asClerk, () -> Baobab.query("Task")
                .select("subject", "project.project_name").where("subject", "like", "%" + suffix).orderBy("subject").rows());
        // Only the clerk's own tasks, and a project they may not read shows as empty rather than its name.
        assertThat(rows).extracting(row -> row.get("subject")).containsExactly("Mine in closed " + suffix, "Mine in open " + suffix);
        assertThat(rows.get(0).get("project.project_name")).isNull();
        assertThat(rows.get(1).get("project.project_name")).isEqualTo("Mine " + suffix);
        long counted = TenantContext.callAs(asClerk, () -> Baobab.query("Task").where("subject", "like", "%" + suffix).total());
        assertThat(counted).isEqualTo(2);
        Map<String, Object> grouped = TenantContext.callAs(asClerk, () -> Baobab.query("Task").where("subject", "like", "%" + suffix)
                .count("tasks").totals());
        assertThat(grouped.get("tasks")).isEqualTo(2L);

        // A hidden field can't be shown, filtered or grouped by, and a type the user may not read can't be followed.
        TenantExecution asMask = new TenantExecution("default", mask, Set.of(), false);
        assertThatThrownBy(() -> TenantContext.callAs(asMask, () -> Baobab.query("Task").groupBy("status").count().rows()))
                .isInstanceOf(BaobabPermissionDeniedException.class).hasMessageContaining("hidden");
        assertThatThrownBy(() -> TenantContext.callAs(asMask, () -> Baobab.query("Task").select("subject").where("status", "=", "Done").rows()))
                .isInstanceOf(BaobabPermissionDeniedException.class);
        assertThatThrownBy(() -> TenantContext.callAs(asClerk, () -> Baobab.query("Role").rows()))
                .isInstanceOf(BaobabPermissionDeniedException.class);
    }

    /** What the list in REST and Desk counts for the same user. */
    private long total(String type) throws Exception {
        return Long.parseLong(as(get("/api/document/" + type + "?limit=1"), clerk).andReturn().getResponse().getHeader("X-Total-Count"));
    }

    private static MockHttpServletRequestBuilder search(String text) {
        return get("/api/testapp/tasks").param("query", text);
    }

    private record Created(String name, String id) {}

    private static String task(String subject, String status, Created project) {
        return "{\"subject\": \"" + subject + "\", \"status\": \"" + status + "\", \"project\": \"" + project.id + "\"}";
    }

    private String user(String label, String role) throws Exception {
        String email = label + "@example.org";
        create("User", "{\"email\": \"" + email + "\", \"first_name\": \"" + label + "\", \"primary_role\": \"" + role + "\"}");
        return email;
    }

    private Created create(String type, String body) throws Exception {
        String created = as(post("/api/document/" + type).contentType(MediaType.APPLICATION_JSON).content(body), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return new Created(JsonPath.read(created, "$.name"), JsonPath.read(created, "$.id"));
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}

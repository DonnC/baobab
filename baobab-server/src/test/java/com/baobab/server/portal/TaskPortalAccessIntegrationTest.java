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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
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

/** An app's own SQL through {@code Baobab.readable}: the Task portal shows what REST and Desk would, and no more. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TaskPortalAccessIntegrationTest.Rules.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TaskPortalAccessIntegrationTest {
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
        as(get("/api/task/portal/tasks?limit=100").param("query", suffix), ADMIN).andExpect(jsonPath("$.total").value(3));
        as(get("/api/task/portal/tasks?limit=100").param("query", suffix), clerk).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[*].subject", contains("Mine in closed " + suffix, "Mine in open " + suffix)))
                // The project itself is out of reach, so its name is not given.
                .andExpect(jsonPath("$.items[*].projectName", contains("Mine " + suffix)));
        as(get("/api/task/portal/tasks").param("query", other.name), clerk).andExpect(jsonPath("$.total").value(0));
        long tasks = total("Task"), projects = total("Project");
        as(get("/api/task/portal/overview"), clerk).andExpect(jsonPath("$.total").value(tasks)).andExpect(jsonPath("$.projects").value(projects));
    }

    @Test
    void aSharedTaskAppears() throws Exception {
        TenantContext.callAs(new TenantExecution("default", ADMIN, Set.of(), false), () -> {
            Baobab.sharing().share(Baobab.get("Task", other.name).orElseThrow(), RecordGrant.user(clerk));
            return null;
        });
        as(get("/api/task/portal/tasks?limit=100").param("query", suffix), clerk).andExpect(jsonPath("$.items[*].name", hasItem(other.name))).andExpect(jsonPath("$.total").value(3));
    }

    @Test
    void hiddenFieldsAreNotShownFilteredOrCounted() throws Exception {
        as(get("/api/task/portal/tasks?limit=100").param("query", mine.name), mask).andExpect(jsonPath("$.items[0].subject").value("Hidden"))
                .andExpect(jsonPath("$.items[0].status").doesNotExist());
        as(get("/api/task/portal/tasks").param("query", suffix), mask).andExpect(jsonPath("$.total").value(0));
        as(get("/api/task/portal/tasks").param("status", "Blocked"), mask).andExpect(status().isBadRequest());
        as(get("/api/task/portal/overview"), mask).andExpect(jsonPath("$.blocked").doesNotExist())
                .andExpect(jsonPath("$.overdue").doesNotExist());
    }

    @Test
    void readableRefusesATypeTheUserCannotRead() {
        assertThatThrownBy(() -> TenantContext.callAs(new TenantExecution("default", clerk, Set.of(), false), () -> Baobab.readable("Role")))
                .isInstanceOf(BaobabPermissionDeniedException.class);
        Map<UUID, Map<String, Object>> loaded = TenantContext.callAs(new TenantExecution("default", clerk, Set.of(), false),
                () -> Baobab.readable("Task").load(List.of(UUID.fromString(other.id), UUID.fromString(mine.id))));
        assertThat(loaded).containsOnlyKeys(UUID.fromString(mine.id));
    }

    /** What the list in REST and Desk counts for the same user. */
    private long total(String type) throws Exception {
        return Long.parseLong(as(get("/api/document/" + type + "?limit=1"), clerk).andReturn().getResponse().getHeader("X-Total-Count"));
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

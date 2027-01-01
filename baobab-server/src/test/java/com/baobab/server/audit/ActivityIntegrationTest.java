package com.baobab.server.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.audit.ActivityQuery;
import com.baobab.core.audit.ActivityStep;
import com.baobab.core.audit.ActivityTimeline;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.service.DocumentService;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes = BaobabServerApplication.class,
        properties = {"baobab.scheduling.enabled=false", "baobab.audit.track-views=Project"})
@AutoConfigureMockMvc
@Import(ActivityIntegrationTest.Rules.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ActivityIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    static class Rules {
        /** Investigators may replay, but never see what a task's description was. */
        @Bean
        BaobabFieldPolicy replayPolicy() {
            return new BaobabFieldPolicy() {
                @Override public boolean requiresFullRecord() {
                    return false;
                }

                @Override public Set<String> hiddenFields(String type) {
                    boolean investigator = TenantContext.current().map(TenantExecution::userId).orElse("").startsWith("investigator");
                    return investigator && "Task".equals(type) ? Set.of("description") : Set.of();
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @MockitoBean WorkspaceBaobabDocumentBlueprintWriter blueprints;
    @MockitoSpyBean BaobabGeneratorService generator;
    @Autowired TransactionTemplate transactions;
    @Autowired DocumentService<BaobabDocument> documents;

    @Test
    void anAppRecordsItsOwnStepsAndAsksWhereARecordIs() throws Exception {
        String name = task("Custom");
        BaobabDocument task = document(name);
        asAdmin(() -> {
            Baobab.activity().record("loan.submitted", task);
            return null;
        });
        latest(task, "loan.*", "loan.submitted");
        asAdmin(() -> {
            Baobab.activity().event("loan.approved").about(task).label("Approved by the branch").detail("amount", 12000).record();
            return null;
        });
        ActivityStep approved = latest(task, "loan.*", "loan.approved");
        assertThat(approved.label()).isEqualTo("Approved by the branch");
        assertThat(approved.details()).containsEntry("amount", 12000);
        assertThat(asAdmin(() -> Baobab.activity().history(task, "loan.*", 10))).extracting(ActivityStep::action)
                .containsExactly("loan.approved", "loan.submitted");
        assertThat(asAdmin(() -> Baobab.activity().latest(task, "loan.paid"))).isEmpty();

        // With the caller's transaction: rolled back together.
        asAdmin(() -> transactions.execute(status -> {
            Baobab.activity().event("loan.paid").about(task).recordNow();
            status.setRollbackOnly();
            return null;
        }));
        assertThat(asAdmin(() -> Baobab.activity().latest(task, "loan.paid"))).isEmpty();
        assertThatThrownBy(() -> asAdmin(() -> Baobab.activity().timeline(new ActivityQuery(null, null, null, null, null, null))))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void replaysWhatAPersonDidWithinWhatTheReaderMaySee() throws Exception {
        String name = task("Replay");
        mvc.perform(as(ADMIN, put("/api/document/Task/" + name)).contentType("application/json")
                .content("{\"subject\": \"=SUM(1)\", \"description\": \"kept private\"}")).andExpect(status().isOk());
        String id = document(name).getId().toString();

        String changed = "$.steps[?(@.action == 'document.updated')].changes[*].field";
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> record(ADMIN, id).andExpect(status().isOk())
                .andExpect(jsonPath(changed, Matchers.hasItems("subject", "description")))
                .andExpect(jsonPath("$.sessions[0].estimated").value(true)).andExpect(jsonPath("$.steps[0].session").value("~1")));
        mvc.perform(as(ADMIN, get("/api/activity/timeline.csv")).param("document_type", "Task").param("document_id", id))
                .andExpect(status().isOk()).andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("document.updated").contains("-> =SUM(1)").doesNotContain(",\"="));
        // Looking is recorded too.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> record(ADMIN, id)
                .andExpect(jsonPath("$.steps[?(@.action == 'activity.replayed')]", Matchers.not(Matchers.empty()))));

        String reader = user("investigator-reader", role(""));
        record(reader, id).andExpect(status().isForbidden()); // reading activity is not replaying it
        mvc.perform(as(reader, get("/api/audit/access"))).andExpect(jsonPath("$.replay").value(false));
        String investigator = user("investigator", role(", \"actions\": \"replay\""));
        mvc.perform(as(investigator, get("/api/audit/access"))).andExpect(jsonPath("$.replay").value(true));
        record(investigator, id).andExpect(status().isOk()).andExpect(jsonPath(changed, Matchers.hasItem("subject")))
                .andExpect(jsonPath(changed, Matchers.not(Matchers.hasItem("description"))));
    }

    @Test
    void recordsWhoOpenedATrackedRecord() throws Exception {
        String project = create("Project", "{\"project_name\": \"Viewed " + UUID.randomUUID() + "\", \"status\": \"Planning\"}");
        mvc.perform(as(ADMIN, get("/api/document/Project/" + project))).andExpect(status().isOk());
        String untracked = task("Untracked");
        mvc.perform(as(ADMIN, get("/api/document/Task/" + untracked))).andExpect(status().isOk());
        ActivityQuery person = ActivityQuery.person(ADMIN, Instant.now().minusSeconds(60), Instant.now().plusSeconds(60));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            ActivityTimeline seen = asAdmin(() -> Baobab.activity().timeline(person));
            assertThat(seen.steps()).filteredOn(step -> "document.viewed".equals(step.action()))
                    .extracting(ActivityStep::documentType).contains("Project").doesNotContain("Task");
        });
    }

    @Test
    void aDocumentTypeTurnsItOnForItself() throws Exception {
        Mockito.doNothing().when(generator).generate(ArgumentMatchers.any(),
                ArgumentMatchers.anyString(), ArgumentMatchers.anyString());
        mvc.perform(as(ADMIN, put("/api/core/document/ViewedNote/authoring")).contentType("application/json").content("""
                { "vant_schema": { "name": "ViewedNote", "module": "testapp", "description": "Viewed Note",
                  "metadata": { "resource_label": "Viewed Note", "table_name": "tabViewedNote", "tenant_scoped": true,
                    "autoname": "UUID", "track_views": true },
                  "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "c", "fields": [
                    { "id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data" } ] }] }] } }
                """)).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> mvc.perform(as(ADMIN, get("/api/activity/timeline")).param("person", ADMIN))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("document.designed").containsPattern("\"track_views\"\\s*:\\s*true").contains("fields_added")));
        String note = create("ViewedNote", "{\"title\": \"Seen\"}");
        mvc.perform(as(ADMIN, get("/api/document/ViewedNote/" + note))).andExpect(status().isOk());
        BaobabDocument stored = asAdmin(() -> documents.getDocument("ViewedNote", note).orElseThrow());
        latest(stored, "document.viewed", "document.viewed");
        mvc.perform(as(ADMIN, get("/api/core/document/ViewedNote/authoring"))).andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).containsPattern("\"track_views\"\\s*:\\s*true"));
    }

    private ActivityStep latest(BaobabDocument about, String actions, String expected) {
        return await().atMost(Duration.ofSeconds(10)).until(() -> asAdmin(() -> Baobab.activity().latest(about, actions)).orElse(null),
                step -> step != null && expected.equals(step.action()));
    }

    private ResultActions record(String actor, String id) throws Exception {
        return mvc.perform(as(actor, get("/api/activity/timeline")).param("document_type", "Task").param("document_id", id));
    }

    private BaobabDocument document(String name) {
        return asAdmin(() -> documents.getDocument("Task", name).orElseThrow());
    }

    private String task(String subject) throws Exception {
        return create("Task", "{\"subject\": \"" + subject + " " + UUID.randomUUID() + "\", \"status\": \"Blocked\"}");
    }

    private String role(String auditGrant) throws Exception {
        String role = create("Role", "{\"role_name\": \"Investigator " + UUID.randomUUID() + "\"}", "$.id");
        for (String type : new String[] {"Task", "Version", "AuditEvent"}) {
            create("RolePermission", "{\"role\": \"" + role + "\", \"document_type\": \"" + type + "\", \"has_read\": true"
                    + ("AuditEvent".equals(type) ? auditGrant : "") + "}");
        }
        return role;
    }

    private String user(String prefix, String role) throws Exception {
        String email = prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.org";
        create("User", "{\"email\": \"" + email + "\", \"first_name\": \"" + prefix + "\", \"primary_role\": \"" + role + "\"}");
        return email;
    }

    private String create(String type, String body) throws Exception {
        return create(type, body, "$.name");
    }

    private String create(String type, String body, String path) throws Exception {
        return JsonPath.read(mvc.perform(as(ADMIN, post("/api/document/" + type)).contentType("application/json").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), path);
    }

    private static <T> T asAdmin(Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution("default", ADMIN, Set.of(), false), work::get);
    }

    private static MockHttpServletRequestBuilder as(String actor, MockHttpServletRequestBuilder request) {
        return request.header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, actor);
    }
}

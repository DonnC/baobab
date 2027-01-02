package com.baobab.server.document;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Final documents over REST: draft, submit, the lock that follows, cancel, links to cancelled records and amend. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FinalDocumentIntegrationTest {
    private static final String TYPE = "FinalProbe", USE = "FinalProbeUse", FLOW = "FinalProbeFlow";
    private static final String SHEET = "FinalProbeSheet", LINE = "FinalProbeLine";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final AtomicInteger SUBMITTED = new AtomicInteger(), CANCELLED = new AtomicInteger(), AMENDED = new AtomicInteger();

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BResourceRegistry registry;
    @Autowired private HookManager hooks;

    @BeforeEach
    void define() {
        if (registry.find(TYPE).isPresent()) return;
        boolean postgres = jdbc.execute((Connection connection) -> connection.getMetaData().getDatabaseProductName())
                .toLowerCase(Locale.ROOT).contains("postgres");
        String json = postgres ? "jsonb" : "clob";
        String columns = "id uuid PRIMARY KEY, name varchar(140) NOT NULL, tenant_id varchar(140) NOT NULL, owner varchar(140),"
                + " created_at timestamp with time zone NOT NULL, modified_at timestamp with time zone NOT NULL, created_by varchar(140),"
                + " modified_by varchar(140), docstatus integer NOT NULL, version integer NOT NULL, additional_data " + json + " NOT NULL";
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabFinalProbe (" + columns + ", label varchar(255), amended_from uuid)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabFinalProbeUse (" + columns + ", probe uuid, amended_from uuid)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabFinalProbeFlow (" + columns + ", label varchar(255), amended_from uuid)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabFinalProbeSheet (" + columns + ", amended_from uuid)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS tabFinalProbeLine (" + columns + ", probe uuid, parent_id uuid, parenttype varchar(140),"
                + " parentfield varchar(140), idx integer)");
        registry.register(new BResourceDefinition(LINE, "Final Probe Line", "Test", null, true, "UUID", false, false, false,
                null, false, false, List.of(
                new BFieldDefinition("l-probe", "probe", "Probe", BFieldType.LINK, FieldStorage.PHYSICAL, false, null, false, true, TYPE)),
                null, null, false));
        registry.register(new BResourceDefinition(SHEET, "Final Probe Sheet", "Test", null, true, "UUID", false, false, false,
                null, false, false, List.of(
                new BFieldDefinition("s-lines", "lines", "Lines", BFieldType.TABLE, FieldStorage.JSONB, false, null, false, false, LINE)),
                null, null, true));
        registry.register(new BResourceDefinition(FLOW, "Final Probe Flow", "Test", null, true, "UUID", true, false, false,
                null, false, false, List.of(
                new BFieldDefinition("w-label", "label", "Label", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, true)),
                null, null, true));
        registry.register(new BResourceDefinition(TYPE, "Final Probe", "Test", null, true, "UUID", true, false, false,
                null, false, false, List.of(
                new BFieldDefinition("f-label", "label", "Label", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, true),
                new BFieldDefinition("f-hours", "hours", "Hours", BFieldType.FLOAT, FieldStorage.JSONB, false, null, false, false),
                new BFieldDefinition("f-note", "note", "Note", BFieldType.DATA, FieldStorage.JSONB, false, null, false, false)),
                null, null, true));
        registry.register(new BResourceDefinition(USE, "Final Probe Use", "Test", null, true, "UUID", false, false, false,
                null, false, false, List.of(
                new BFieldDefinition("u-probe", "probe", "Probe", BFieldType.LINK, FieldStorage.PHYSICAL, false, null, false, true, TYPE)),
                null, null, true));
        hooks.register(TYPE, HookEvent.ON_SUBMIT, (document, context) -> SUBMITTED.incrementAndGet());
        hooks.register(TYPE, HookEvent.ON_CANCEL, (document, context) -> CANCELLED.incrementAndGet());
        hooks.register(TYPE, HookEvent.ON_AMEND, (document, context) -> {
            assertThat(context.oldDocument().isCancelled()).isTrue();
            AMENDED.incrementAndGet();
        });
    }

    @Test
    void aDraftIsSubmittedThenLockedCancelledAndAmended() throws Exception {
        String name = create("{\"label\":\"Week 1\",\"hours\":40}");
        // A save never moves the status itself.
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Week 1\",\"hours\":38,\"docstatus\":1}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.docstatus").value(0));

        int submittedBefore = SUBMITTED.get();
        as(post("/api/document/" + TYPE + "/" + name + "/submit"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.docstatus").value(1));
        assertThat(SUBMITTED.get()).isEqualTo(submittedBefore + 1);
        as(post("/api/document/" + TYPE + "/" + name + "/submit"), ADMIN).andExpect(status().isBadRequest());

        // Submitted: nothing changes; a wrong record is cancelled and amended.
        String refused = as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Week 2\",\"hours\":38}"), ADMIN)
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("is submitted").contains("Label");
        assertThat(as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Week 1\",\"hours\":38.0,\"note\":\"Paid on Friday\"}"), ADMIN)
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString()).contains("Note");
        as(delete("/api/document/" + TYPE + "/" + name), ADMIN).andExpect(status().isBadRequest());

        // A submitted record that links to it holds the cancel back, and is named.
        String use = createUse(id(name));
        as(post("/api/document/" + USE + "/" + use + "/submit"), ADMIN).andExpect(status().isOk());
        String held = as(post("/api/document/" + TYPE + "/" + name + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Hours were wrong\"}"), ADMIN).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(held).contains("Final Probe Use " + use);
        as(post("/api/document/" + USE + "/" + use + "/cancel"), ADMIN).andExpect(status().isOk());

        int cancelledBefore = CANCELLED.get();
        as(post("/api/document/" + TYPE + "/" + name + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Hours were wrong\"}"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.docstatus").value(2)).andExpect(jsonPath("$.cancel_reason").value("Hours were wrong"));
        assertThat(CANCELLED.get()).isEqualTo(cancelledBefore + 1);
        // Cancelled: nothing changes, and new links refuse it.
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Week 1\",\"hours\":38,\"note\":\"Changed\"}"), ADMIN).andExpect(status().isBadRequest());
        String linked = as(post("/api/document/" + USE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"probe\":\"" + id(name) + "\"}"), ADMIN).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(linked).contains("is cancelled");

        // A cancelled record prints CANCELLED across the page; a submitted one prints plain.
        assertThat(as(MockMvcRequestBuilders.get("/api/print/" + TYPE + "/" + name), ADMIN)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).contains("id=\"print-stamp\">CANCELLED");

        int amendedBefore = AMENDED.get();
        String draft = as(post("/api/document/" + TYPE + "/" + name + "/amend"), ADMIN).andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name + "-1")).andExpect(jsonPath("$.docstatus").value(0))
                .andExpect(jsonPath("$.label").value("Week 1")).andExpect(jsonPath("$.amended_from").value(id(name)))
                .andReturn().getResponse().getContentAsString();
        assertThat(draft).doesNotContain("Hours were wrong");
        assertThat(AMENDED.get()).isEqualTo(amendedBefore + 1);
        as(post("/api/document/" + TYPE + "/" + name + "/amend"), ADMIN).andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name + "-2"));
        // The amended copy is a normal draft: it can be changed and submitted.
        as(put("/api/document/" + TYPE + "/" + name + "-1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Week 1\",\"hours\":36}"), ADMIN).andExpect(status().isOk());
        as(post("/api/document/" + TYPE + "/" + name + "-1/submit"), ADMIN).andExpect(status().isOk());
        assertThat(as(MockMvcRequestBuilders.get("/api/print/" + TYPE + "/" + name + "-1"), ADMIN)
                .andReturn().getResponse().getContentAsString()).doesNotContain("print-stamp");
        // Only a cancelled record is amended.
        as(post("/api/document/" + TYPE + "/" + name + "-1/amend"), ADMIN).andExpect(status().isBadRequest());

        // Versions are written after commit, so they may take a moment.
        String versions = "";
        for (int tries = 0; tries < 50 && !(versions.contains("Submitted") && versions.contains("Cancelled")); tries++) {
            versions = String.join("\n", jdbc.queryForList("SELECT CAST(additional_data AS varchar) FROM tabVersion WHERE ref_id = ?",
                    String.class, UUID.fromString(id(name))));
            if (!versions.contains("Cancelled")) Thread.sleep(100);
        }
        assertThat(versions).contains("docstatus").contains("Submitted").contains("Cancelled");
    }

    @Test
    void submittedRecordsWhoseRowsLinkToItHoldTheCancelBack() throws Exception {
        String name = create("{\"label\":\"Week 9\",\"hours\":8}");
        as(post("/api/document/" + TYPE + "/" + name + "/submit"), ADMIN).andExpect(status().isOk());
        String sheet = JsonPath.read(as(post("/api/document/" + SHEET).contentType(MediaType.APPLICATION_JSON)
                .content("{\"lines\":[{\"probe\":\"" + id(name) + "\"}]}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.name");
        as(post("/api/document/" + SHEET + "/" + sheet + "/submit"), ADMIN).andExpect(status().isOk());

        String held = as(post("/api/document/" + TYPE + "/" + name + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Wrong week\"}"), ADMIN).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(held).contains("Final Probe Sheet " + sheet);

        as(post("/api/document/" + SHEET + "/" + sheet + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Redo\"}"), ADMIN).andExpect(status().isOk());
        as(post("/api/document/" + TYPE + "/" + name + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Wrong week\"}"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void theLastApprovalOfAWorkflowSubmitsTheRecord() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String reviewers = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Flow reviewers " + suffix + "\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String reviewer = person("flow-reviewer-" + suffix, reviewers);
        String reviewerRole = JsonPath.read(as(MockMvcRequestBuilders.get(
                "/api/document/Role/" + reviewers), ADMIN).andReturn().getResponse().getContentAsString(), "$.name");
        String definition = "{\"workflow\": \"Flow " + suffix + "\", \"document\": \"" + FLOW + "\", \"states\": ["
                + "{\"name\": \"Draft\", \"kind\": \"draft\", \"editable_by\": \"maker\"},"
                + "{\"name\": \"Review\", \"kind\": \"review\", \"approvers\": {\"role\": \"" + reviewerRole + "\"}},"
                + "{\"name\": \"Approved\", \"kind\": \"final\", \"outcome\": \"approved\", \"submits\": true}],"
                + "\"transitions\": [{\"from\": \"Draft\", \"action\": \"Submit\", \"to\": \"Review\"},"
                + "{\"from\": \"Review\", \"action\": \"Approve\", \"to\": \"Approved\"}]}";
        as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content("{\"definition\": "
                + BaobabJsonUtils.toJson(definition) + ", \"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isCreated());
        String name = JsonPath.read(as(post("/api/document/" + FLOW).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Needs a yes\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.name");
        as(post("/api/workflow/" + FLOW + "/" + name + "/actions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Submit\"}"), ADMIN).andExpect(status().isOk());
        as(MockMvcRequestBuilders.get("/api/document/" + FLOW + "/" + name), ADMIN)
                .andExpect(jsonPath("$.docstatus").value(0));
        // The reviewer has no submit action of their own: the workflow is the authority.
        as(post("/api/workflow/" + FLOW + "/" + name + "/actions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Approve\"}"), reviewer).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Approved"));
        as(MockMvcRequestBuilders.get("/api/document/" + FLOW + "/" + name), ADMIN)
                .andExpect(jsonPath("$.docstatus").value(1));
        // The finished workflow locks the fields, but not the cancel: its reason is the lifecycle's own field.
        as(post("/api/document/" + FLOW + "/" + name + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"Approved by mistake\"}"), ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.docstatus").value(2));
        // The amended copy starts the workflow again from its draft.
        String copy = JsonPath.read(as(post("/api/document/" + FLOW + "/" + name + "/amend"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.name");
        as(MockMvcRequestBuilders.get("/api/workflow/" + FLOW + "/" + copy), ADMIN)
                .andExpect(jsonPath("$.state").value("Draft"));
    }

    @Test
    void aWorkflowStepThatSubmitsMustBeAnApprovedEnd() throws Exception {
        String definition = "{\"workflow\": \"Bad " + UUID.randomUUID() + "\", \"document\": \"" + FLOW + "\", \"states\": ["
                + "{\"name\": \"Draft\", \"kind\": \"draft\", \"submits\": true},"
                + "{\"name\": \"Approved\", \"kind\": \"final\", \"outcome\": \"approved\"}],"
                + "\"transitions\": [{\"from\": \"Draft\", \"action\": \"Submit\", \"to\": \"Approved\"}]}";
        String body = as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content("{\"definition\": "
                + BaobabJsonUtils.toJson(definition) + ", \"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("submits");
    }

    @Test
    void manyDraftsAreSubmittedAndCancelledInTheBackground() throws Exception {
        String batch = "Batch " + UUID.randomUUID().toString().substring(0, 8);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            names.add(JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"label\":\"" + batch + "\",\"hours\":" + (i + 1) + "}"), ADMIN).andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString(), "$.name"));
        }
        as(post("/api/document/" + TYPE + "/" + names.getFirst() + "/submit"), ADMIN).andExpect(status().isOk());
        String filters = "{\"filters\": [[\"label\",\"=\",\"" + batch + "\"]]";
        as(post("/api/document/" + TYPE + "/submit-all").contentType(MediaType.APPLICATION_JSON).content(filters + "}"), ADMIN)
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.job").isNotEmpty());
        awaitStatus(batch, 1, 5);
        as(post("/api/document/" + TYPE + "/cancel-all").contentType(MediaType.APPLICATION_JSON)
                .content(filters + ", \"reason\": \"Wrong week\"}"), ADMIN).andExpect(status().isAccepted());
        awaitStatus(batch, 2, 5);
        assertThat(jdbc.queryForList("SELECT CAST(additional_data AS varchar) FROM tabFinalProbe WHERE label = ?", String.class, batch))
                .allMatch(data -> data.contains("Wrong week"));
    }

    private void awaitStatus(String label, int docstatus, int count) throws InterruptedException {
        Integer found = 0;
        for (int tries = 0; tries < 100 && !Integer.valueOf(count).equals(found); tries++) {
            if (tries > 0) Thread.sleep(100);
            found = jdbc.queryForObject("SELECT COUNT(*) FROM tabFinalProbe WHERE label = ? AND docstatus = ?", Integer.class, label, docstatus);
        }
        assertThat(found).isEqualTo(count);
    }

    @Autowired private List<BaobabAiTool> tools;

    @Test
    void theAssistantSubmitsOnlyWhatTheUserSaw() throws Exception {
        BaobabAiTool tool = tools.stream().filter(candidate -> candidate.name().equals("finalDocumentStep")).findFirst().orElseThrow();
        String name = JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Asked\",\"hours\":3}"), ADMIN).andReturn().getResponse().getContentAsString(), "$.name");
        Map<String, Object> input = new HashMap<>(Map.of("document_type", TYPE, "name", name, "step", "submit"));
        BaobabAiApproval card = asAdmin(() -> tool.approval(input, null));
        assertThat(card.pinned()).containsEntry("status", "Draft");
        assertThat(card.changes()).containsKey("Status");
        // Without the card, nothing happens.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> asAdmin(() -> tool.execute(input, null))).hasMessageContaining("no card");
        // Someone else submits it before the user allows the card: refused.
        as(post("/api/document/" + TYPE + "/" + name + "/submit"), ADMIN).andExpect(status().isOk());
        Map<String, Object> sent = new HashMap<>(input);
        sent.putAll(card.pinned());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> asAdmin(() -> tool.execute(sent, null))).hasMessageContaining("is now Submitted");
        // A fresh card cancels it.
        Map<String, Object> cancel = new HashMap<>(Map.of("document_type", TYPE, "name", name, "step", "cancel", "reason", "Duplicate"));
        cancel.putAll(asAdmin(() -> tool.approval(cancel, null)).pinned());
        assertThat(asAdmin(() -> tool.execute(cancel, null)).toString()).contains("Cancelled");
    }

    private static <T> T asAdmin(Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution("default", ADMIN, Set.of(), false), work);
    }

    @Test
    void submittingNeedsTheSubmitAction() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String writer = person("writer-" + suffix, role("Writer " + suffix, ""));
        String name = create("{\"label\":\"Mine\"}");
        as(post("/api/document/" + TYPE + "/" + name + "/submit"), writer).andExpect(status().isForbidden());
        String submitter = person("submitter-" + suffix, role("Submitter " + suffix, ", \"actions\": \"submit\""));
        as(post("/api/document/" + TYPE + "/" + name + "/submit"), submitter).andExpect(status().isOk());
        as(post("/api/document/" + TYPE + "/" + name + "/cancel"), submitter).andExpect(status().isForbidden());
    }

    @Test
    void aTypeThatIsNotFinalHasNoSubmit() throws Exception {
        as(post("/api/document/Role/whatever/submit"), ADMIN).andExpect(status().isBadRequest());
    }

    private String create(String json) throws Exception {
        return JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON).content(json), ADMIN)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.docstatus").value(0))
                .andReturn().getResponse().getContentAsString(), "$.name");
    }

    private String createUse(String probeId) throws Exception {
        return JsonPath.read(as(post("/api/document/" + USE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"probe\":\"" + probeId + "\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.name");
    }

    private String id(String name) {
        return jdbc.queryForObject("SELECT CAST(id AS varchar) FROM tabFinalProbe WHERE name = ?", String.class, name);
    }

    private String role(String label, String actions) throws Exception {
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + label + "\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content("{\"role\": \"" + role
                + "\", \"document_type\": \"" + TYPE + "\", \"has_read\": true, \"has_write\": true, \"has_create\": true" + actions + "}"), ADMIN)
                .andExpect(status().isCreated());
        return role;
    }

    private String person(String label, String role) throws Exception {
        String email = label + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email
                + "\", \"first_name\": \"" + label + "\", \"primary_role\": \"" + role + "\"}"), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}

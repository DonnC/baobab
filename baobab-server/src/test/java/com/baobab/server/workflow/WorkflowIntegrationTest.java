package com.baobab.server.workflow;

import com.baobab.core.Baobab;
import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Stage;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The test app's Purchase Approval: manager, then two of the committee above 1,000, with returns and corrections. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkflowIntegrationTest {
    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String TYPE = "PurchaseRequest";

    @Autowired private MockMvc mvc;
    @Autowired private BResourceRegistry registry;
    @Autowired private WorkflowActTool actTool;
    @Autowired private HookManager hookManager;

    private String maker;
    private String manager;
    private List<String> committee;

    @BeforeEach
    void people() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String purchaser = role("Purchaser " + suffix);
        grant(purchaser, TYPE, "\"has_read\": true, \"has_write\": true, \"has_create\": true, \"has_delete\": true");
        String managers = roleNamed("Purchase Manager");
        String members = roleNamed("Purchase Committee");
        maker = user("maker-" + suffix, purchaser);
        manager = user("manager-" + suffix, managers);
        committee = List.of(user("c1-" + suffix, members), user("c2-" + suffix, members), user("c3-" + suffix, members));
    }

    @Test
    void aLargePurchaseGoesThroughTheManagerAndTwoOfTheCommittee() throws Exception {
        String name = create("Laptops", 5000);
        as(get("/api/document/" + TYPE + "/" + name), maker).andExpect(jsonPath("$.workflow_state").value("Draft"));
        stateOf(name, maker).andExpect(jsonPath("$.state").value("Draft")).andExpect(jsonPath("$.my_part").value("maker"))
                .andExpect(jsonPath("$.actions[*].action", contains("Submit", "Cancel")));

        act(name, "Submit", null, maker).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Manager Approval"));
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 9000}"), maker)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BB-73"));
        stateOf(name, maker).andExpect(jsonPath("$.my_part").value("maker")).andExpect(jsonPath("$.actions").isEmpty());
        act(name, "Approve", null, maker).andExpect(status().isForbidden());

        act(name, "Approve", null, manager).andExpect(jsonPath("$.state").value("Committee"));
        // Notes open at Committee for the committee only; the maker, who may write the request, cannot change them.
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"notes\": \"from the maker\"}"), maker)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BB-73"));
        String first = committee.get(0);
        // The committee has no rights on purchases; the workflow shares each request with the people of its step.
        as(get("/api/workflow/pending"), first).andExpect(status().isOk()).andExpect(jsonPath("$[*].name", hasItem(name)));
        String step = JsonPath.read(stateOf(name, first).andExpect(jsonPath("$.my_part").value("approver"))
                .andExpect(jsonPath("$.needed[0].need").value(2)).andReturn().getResponse().getContentAsString(), "$.step");

        act(name, "Approve", null, first).andExpect(jsonPath("$.moved").value(false)).andExpect(jsonPath("$.state").value("Committee"));
        act(name, "Approve", null, first).andExpect(status().isForbidden());
        as(post("/api/workflow/" + TYPE + "/" + name + "/actions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Approve\", \"expected_step\": \"not-" + step + "\"}"), committee.get(1)).andExpect(status().isConflict());
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"notes\": \"Checked the quote\"}"), ADMIN)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BB-73"));
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"notes\": \"Checked the quote\"}"), committee.get(1))
                .andExpect(status().isOk());

        act(name, "Ask manager", null, committee.get(1)).andExpect(status().isUnprocessableContent());
        act(name, "Ask manager", "Which supplier?", committee.get(1)).andExpect(jsonPath("$.state").value("Manager Approval"));
        stateOf(name, manager).andExpect(jsonPath("$.round").value(2));
        act(name, "Approve", null, manager).andExpect(jsonPath("$.state").value("Committee"));
        act(name, "Approve", null, first).andExpect(jsonPath("$.moved").value(false));
        String key = UUID.randomUUID().toString();
        as(post("/api/workflow/" + TYPE + "/" + name + "/actions").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Approve\"}"), committee.get(2)).andExpect(jsonPath("$.state").value("Approved"));
        as(post("/api/workflow/" + TYPE + "/" + name + "/actions").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Approve\"}"), committee.get(2)).andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Already done."));

        as(get("/api/document/" + TYPE + "/" + name), maker).andExpect(jsonPath("$.workflow_state").value("Approved"));
        stateOf(name, maker).andExpect(jsonPath("$.status").value("Done")).andExpect(jsonPath("$.outcome").value("approved"));
        as(get("/api/workflow/" + TYPE + "/" + name + "/journey"), maker).andExpect(status().isOk())
                .andExpect(jsonPath("$.steps[0].state").value("Committee"))
                .andExpect(jsonPath("$.steps[0].decisions.length()").value(2))
                .andExpect(jsonPath("$.steps[*].state", hasItem("Draft")));
        as(get("/api/workflow/pending"), first).andExpect(jsonPath("$[*].name", not(hasItem(name))));
        as(delete("/api/document/" + TYPE + "/" + name), maker).andExpect(status().isUnprocessableContent());
    }

    @Test
    void aSmallPurchaseNeedsOnlyTheManager() throws Exception {
        String name = create("Pens", 50);
        act(name, "Submit", null, maker);
        act(name, "Approve", null, manager).andExpect(jsonPath("$.state").value("Approved"));
        // The state lives in the record's JSON data and filters like any field; the type is marked in the document list.
        as(get("/api/document/" + TYPE).param("filters", "[[\"workflow_state\",\"=\",\"Approved\"]]"), maker).andExpect(jsonPath("$[*].name", hasItem(name)));
        as(get("/api/core/document"), ADMIN).andExpect(jsonPath("$[?(@.resource_name == '" + TYPE + "')].workflow", contains(true)));
        Assertions.assertEquals(FieldStorage.JSONB,
                registry.getRequired(TYPE).fieldMap().get("workflow_state").storage());
    }

    @Test
    void aRequestKeyStandsOnlyForThePersonWhoSentIt() throws Exception {
        String name = create("Server", 8000);
        act(name, "Submit", null, maker);
        act(name, "Approve", null, manager);
        String key = UUID.randomUUID().toString();
        as(post("/api/workflow/" + TYPE + "/" + name + "/actions").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Approve\"}"), committee.get(0)).andExpect(jsonPath("$.moved").value(false));
        // Another member who happens to send the same key is counted, not told it was already done.
        as(post("/api/workflow/" + TYPE + "/" + name + "/actions").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Approve\"}"), committee.get(1)).andExpect(jsonPath("$.state").value("Approved"));
    }

    @Test
    void oneCommitteeRejectionEndsIt() throws Exception {
        String name = create("Car", 20000);
        act(name, "Submit", null, maker);
        act(name, "Approve", null, manager);
        act(name, "Approve", null, committee.get(0));
        act(name, "Reject", "Over budget", committee.get(1)).andExpect(jsonPath("$.state").value("Rejected"));
        stateOf(name, maker).andExpect(jsonPath("$.outcome").value("rejected"));
    }

    @Test
    void correctionsStartTheApprovalsAgainAsANewRevision() throws Exception {
        String name = create("Desks", 3000);
        act(name, "Submit", null, maker);
        act(name, "Return for corrections", "Attach the quote", manager).andExpect(jsonPath("$.state").value("Corrections"));
        stateOf(name, maker).andExpect(jsonPath("$.returned.reason").value("Attach the quote"))
                .andExpect(jsonPath("$.actions[*].action", contains("Resubmit")));
        as(get("/api/workflow/pending"), maker).andExpect(jsonPath("$[*].name", hasItem(name)));
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 800}"), maker)
                .andExpect(status().isOk());
        as(get("/api/workflow/decided"), manager)
                .andExpect(jsonPath("$[0].name").value(name))
                .andExpect(jsonPath("$[0].action").value("Return for corrections"))
                .andExpect(jsonPath("$[0].reason").value("Attach the quote"));
        act(name, "Resubmit", null, maker).andExpect(jsonPath("$.state").value("Manager Approval"));
        stateOf(name, manager).andExpect(jsonPath("$.revision").value(2));
        act(name, "Approve", null, manager).andExpect(jsonPath("$.state").value("Approved"));
    }

    @Test
    void aDocumentWithAWorkflowRecordsChangesAndViews() throws Exception {
        var definition = registry.getRequired(TYPE);
        Assertions.assertTrue(definition.trackChanges() && definition.trackViews());
        // Registering it again, as a design change does, keeps tracking on.
        registry.register(new BResourceDefinition(definition.resourceName(), definition.resourceLabel(),
                definition.module(), definition.tableName(), definition.tenantScoped(), definition.autoname(), false,
                definition.userCannotCreate(), definition.virtualDocument(), definition.persistenceAdapter(), definition.single(), false,
                definition.fields()));
        Assertions.assertTrue(registry.getRequired(TYPE).trackChanges() && registry.getRequired(TYPE).trackViews());
    }

    @Test
    void stageSaysWhereARequestStandsWhateverItsStatesAreCalled() throws Exception {
        // A transition hook sees the record after the move, and became() knows which move got there.
        List<String> seen = new CopyOnWriteArrayList<>();
        hookManager.register(TYPE, HookEvent.WORKFLOW_TRANSITIONED, (document, context) -> {
            if (context.became(Stage::isApproved)) seen.add("became approved");
            if (Baobab.stage((BaobabDocument) document).isInReview()) seen.add("in review");
        });
        String name = create("Chairs", 4000);
        stageOf(name).andExpect(jsonPath("$.progress").value("draft")).andExpect(jsonPath("$.state").value("Draft"))
                .andExpect(jsonPath("$.final_document").value(false));
        act(name, "Submit", null, maker);
        stageOf(name).andExpect(jsonPath("$.progress").value("in_review"));
        act(name, "Return for corrections", "Attach the quote", manager);
        stageOf(name).andExpect(jsonPath("$.progress").value("returned"));
        BaobabDocument returned = asUser(ADMIN, () -> Baobab.get(TYPE, name).orElseThrow());
        act(name, "Resubmit", null, maker);
        act(name, "Approve", null, manager);
        act(name, "Approve", null, committee.get(0));
        act(name, "Approve", null, committee.get(1)).andExpect(jsonPath("$.state").value("Approved"));
        stageOf(name).andExpect(jsonPath("$.progress").value("approved"));
        Assertions.assertEquals(1, seen.stream().filter("became approved"::equals).count());
        Assertions.assertTrue(seen.contains("in review"));

        // The same from Java, and in a hook only on the save that got there.
        BaobabDocument approved = asUser(ADMIN, () -> Baobab.get(TYPE, name).orElseThrow());
        Stage stage = asUser(maker, () -> Baobab.stage(TYPE, name));
        Assertions.assertTrue(stage.isApproved() && stage.isFinished() && !stage.isDraft() && !stage.isSubmitted());
        Assertions.assertEquals("Approved", stage.stateName());
        Assertions.assertTrue(asUser(ADMIN, () -> HookContext.fromTenantContext(approved, returned, HookEvent.AFTER_SAVE, null)
                .became(Stage::isApproved)));
        Assertions.assertFalse(asUser(ADMIN, () -> HookContext.fromTenantContext(approved, approved, HookEvent.AFTER_SAVE, null)
                .became(Stage::isApproved)));

        String rejected = create("Sofa", 9000);
        act(rejected, "Submit", null, maker);
        act(rejected, "Reject", "Not needed", manager);
        stageOf(rejected).andExpect(jsonPath("$.progress").value("rejected"));
        Assertions.assertTrue(asUser(maker, () -> Baobab.stage(TYPE, rejected)).isRejected());
    }

    @Test
    void itsFormShowsTheWorkflowAndHistory() throws Exception {
        as(get("/api/core/document/" + TYPE + "/form-runtime"), ADMIN)
                .andExpect(jsonPath("$.runtime_metadata.workflow").value(true))
                .andExpect(jsonPath("$.vant_schema.metadata.track_changes").value(true))
                .andExpect(jsonPath("$.vant_schema.metadata.track_views").value(true))
                .andExpect(jsonPath("$.vant_schema.sections[0].id").value("baobab_workflow"))
                .andExpect(jsonPath("$.vant_schema.sections[0].locked").value(true))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[0].fieldname").value("workflow_state"));
        // The builder sees the section locked, and a design save leaves it and the state field out of the app's files.
        as(get("/api/core/document/" + TYPE + "/authoring"), ADMIN)
                .andExpect(jsonPath("$.vant_schema.sections[0].id").value("baobab_workflow"));
        Assertions.assertTrue(registry.getRequired(TYPE).fields().stream()
                .anyMatch(field -> field.fieldname().equals("workflow_state")), "the workflow adds its state field");
    }

    @Test
    void previewsTheRouteAndChecksFiles() throws Exception {
        as(post("/api/workflow/" + TYPE + "/preview").contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 2000}"), maker)
                .andExpect(jsonPath("$.steps[*].state", contains("Draft", "Manager Approval", "Committee", "Approved")))
                .andExpect(jsonPath("$.steps[2].approvers").value("2 of Purchase Committee"));
        as(post("/api/workflow/" + TYPE + "/preview").contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 20}"), maker)
                .andExpect(jsonPath("$.steps[*].state", contains("Draft", "Manager Approval", "Approved")));
        as(post("/api/workflow/definitions/validate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"workflow\": \"X\", \"document\": \"PurchaseRequest\", \"states\": [{\"name\": \"A\", \"kind\": \"draft\"},"
                        + " {\"name\": \"B\", \"kind\": \"final\", \"outcome\": \"approved\"}], \"transitions\": [{\"from\": \"A\", \"action\": \"Go\", \"to\": \"B\","
                        + " \"when\": [[\"colour\", \"=\", \"red\"]]}]}"), ADMIN)
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.problems[*]", hasItem(Matchers.containsString("the last move must have no \"when\""))));
        as(get("/api/workflow/definitions/" + TYPE), maker)
                .andExpect(jsonPath("$.workflow").value("Purchase Approval"))
                .andExpect(jsonPath("$.material_fields[0]").value("amount"));
        // The manager reaches records only through step shares, so the document's definition stays closed to them.
        as(get("/api/workflow/definitions/" + TYPE), manager).andExpect(status().isForbidden());
    }

    @Test
    void anAssistantDecisionIsTiedToTheStepItsCardShowed() throws Exception {
        String name = create("Chairs", 300);
        act(name, "Submit", null, maker);
        String read = JsonPath.read(stateOf(name, manager).andReturn().getResponse().getContentAsString(), "$.step");
        Map<String, Object> input = new HashMap<>(Map.of("document_type", TYPE, "name", name, "action", "Approve", "step", read));
        BaobabAiApproval card = asUser(manager, () -> actTool.approval(input, null));
        org.assertj.core.api.Assertions.assertThat(card.pinned()).containsKey("step");
        org.assertj.core.api.Assertions.assertThat(card.changes()).containsKey("Step");

        // Returned, changed and resubmitted before the manager allows the card.
        act(name, "Return for corrections", "Check the price", manager);
        as(put("/api/document/" + TYPE + "/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 900}"), maker).andExpect(status().isOk());
        act(name, "Resubmit", null, maker);
        String fresh = JsonPath.read(stateOf(name, manager).andReturn().getResponse().getContentAsString(), "$.step");

        // The model sends the new step; the card's pin wins, so the decision is refused.
        Map<String, Object> sent = new HashMap<>(input);
        sent.put("step", fresh);
        sent.putAll(card.pinned());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> asUser(manager, () -> actTool.execute(sent, null)))
                .hasMessageContaining("moved on");
        // A card is never made for a step the caller read before the request moved on, as MCP clients would send.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> asUser(manager, () -> actTool.approval(input, null)))
                .hasMessageContaining("moved on since it was read");
        // A call with no card behind it decides nothing.
        Map<String, Object> bare = new HashMap<>(input);
        bare.remove("step");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> asUser(manager, () -> actTool.execute(bare, null)))
                .hasMessageContaining("no card");
        stateOf(name, manager).andExpect(jsonPath("$.state").value("Manager Approval"));
    }

    private static <T> T asUser(String user, Supplier<T> work) {
        return TenantContext.callAs(new TenantExecution(TENANT, user, Set.of(), false), work);
    }

    private String create(String title, int amount) throws Exception {
        return JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"" + title + "\", \"amount\": " + amount + "}"), maker)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
    }

    private ResultActions stateOf(String name, String actor) throws Exception {
        return as(get("/api/workflow/" + TYPE + "/" + name), actor).andExpect(status().isOk());
    }

    private ResultActions stageOf(String name) throws Exception {
        return as(get("/api/workflow/" + TYPE + "/" + name + "/stage"), maker).andExpect(status().isOk());
    }

    private ResultActions act(String name, String action, String reason, String actor) throws Exception {
        String body = "{\"action\": \"" + action + "\"" + (reason == null ? "" : ", \"reason\": \"" + reason + "\"") + "}";
        return as(post("/api/workflow/" + TYPE + "/" + name + "/actions").contentType(MediaType.APPLICATION_JSON).content(body), actor);
    }

    private String roleNamed(String name) throws Exception {
        List<String> found = JsonPath.read(as(get("/api/document/Role").param("filters", "[[\"role_name\",\"=\",\"" + name + "\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id");
        return found.isEmpty() ? role(name) : found.getFirst();
    }

    private String role(String name) throws Exception {
        return JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{\"role_name\": \"" + name + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void grant(String roleId, String documentType, String rights) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content("{\"role\": \"" + roleId
                + "\", \"document_type\": \"" + documentType + "\", " + rights + "}"), ADMIN).andExpect(status().isCreated());
    }

    private String user(String prefix, String roleId) throws Exception {
        String email = prefix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + email + "\", \"first_name\": \"" + prefix + "\", \"primary_role\": \"" + roleId + "\"}"), ADMIN)
                .andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}

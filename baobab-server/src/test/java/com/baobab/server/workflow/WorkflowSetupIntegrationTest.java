package com.baobab.server.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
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
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Workflows made in Desk: drafts, publishing, one published per document, disabling, and who may set them up. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkflowSetupIntegrationTest {
    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private WorkflowStore store;
    @Autowired private WorkflowCatalog catalog;
    @Autowired private com.baobab.core.persistence.BaobabDB db;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private static String definition(String name, String approverRole, String extra) {
        return ("{\"workflow\": \"" + name + "\", \"document\": \"Project\", \"states\": ["
                + "{\"name\": \"Draft\", \"kind\": \"draft\", \"editable_by\": \"maker\"},"
                + "{\"name\": \"Review\", \"kind\": \"review\", \"approvers\": {\"role\": \"" + approverRole + "\"" + extra + "}},"
                + "{\"name\": \"Approved\", \"kind\": \"final\", \"outcome\": \"approved\"}],"
                + "\"transitions\": [{\"from\": \"Draft\", \"action\": \"Submit\", \"to\": \"Review\"},"
                + "{\"from\": \"Review\", \"action\": \"Approve\", \"to\": \"Approved\"}]}");
    }

    private static String body(String definition, String status) {
        return "{\"definition\": " + com.baobab.core.utils.BaobabJsonUtils.toJson(definition) + (status == null ? "" : ", \"status\": \"" + status + "\"") + "}";
    }

    @Test
    void anAdministratorMakesPublishesAndSwapsWorkflows() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String reviewers = role("Reviewers " + suffix);

        // A draft can be saved part done; it governs nothing yet.
        String first = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON)
                .content(body("{\"workflow\": \"Sign-off " + suffix + "\", \"document\": \"Project\"}", null)), ADMIN)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("Draft"))
                .andExpect(jsonPath("$.workflow_name").value("Sign-off " + suffix)));
        as(get("/api/core/document"), ADMIN).andExpect(jsonPath("$[?(@.resource_name == 'Project')].workflow", contains(false)));

        // Publishing checks it in full; a missing app rule says to ask a developer.
        as(put("/api/document/Workflow/" + first).contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Sign-off " + suffix, reviewers, ", \"scope\": \"no.such.scope\""), "Published")), ADMIN)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("Ask a developer")));
        as(put("/api/document/Workflow/" + first).contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Sign-off " + suffix, reviewers, ""), "Published")), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.workflow_version").value(1));
        as(get("/api/core/document"), ADMIN).andExpect(jsonPath("$[?(@.resource_name == 'Project')].workflow", contains(true)));

        // New records now start it.
        String project = id(as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON)
                .content("{\"project_name\": \"P " + suffix + "\"}"), ADMIN).andExpect(status().isCreated()));
        as(get("/api/document/Project/" + project), ADMIN).andExpect(jsonPath("$.workflow_state").value("Draft"));

        // A published version never changes, and it is disabled, not deleted.
        as(put("/api/document/Workflow/" + first).contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Sign-off " + suffix, reviewers, ", \"need\": 1"), null)), ADMIN)
                .andExpect(status().isBadRequest());
        as(delete("/api/document/Workflow/" + first), ADMIN).andExpect(status().isBadRequest());

        // One published workflow per document: another is refused until the first is disabled.
        String second = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Fast track " + suffix, reviewers, ""), null)), ADMIN).andExpect(status().isCreated()));
        as(put("/api/document/Workflow/" + second).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail", containsString("Disable it first")));
        as(put("/api/document/Workflow/" + first).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Disabled\"}"), ADMIN)
                .andExpect(status().isOk());
        as(put("/api/document/Workflow/" + second).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isOk());
        // The record started on the first one keeps it and its state.
        as(get("/api/workflow/Project/" + project), ADMIN).andExpect(jsonPath("$.workflow").value("Sign-off " + suffix));

        // Back to the first in one step: publishing it with replace disables the second in the same transaction.
        as(post("/api/workflow/editor/" + first + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"Published\"}"), ADMIN).andExpect(status().isConflict());
        as(post("/api/workflow/editor/" + first + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"Published\", \"replace\": true}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.disabled").value("Fast track " + suffix));
        as(get("/api/document/Workflow/" + second), ADMIN).andExpect(jsonPath("$.status").value("Disabled"));
        as(get("/api/document/Workflow/" + first), ADMIN).andExpect(jsonPath("$.status").value("Published"));
        as(post("/api/workflow/editor/" + first + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"Disabled\"}"), ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.disabled").doesNotExist());
        // A record saved while its workflow was off joins it once the workflow is on again, with its creator as maker.
        String late = id(as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON)
                .content("{\"project_name\": \"Late " + suffix + "\"}"), ADMIN).andExpect(status().isCreated()));
        as(get("/api/workflow/Project/" + late), ADMIN).andExpect(status().isNoContent());
        as(post("/api/workflow/editor/" + first + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"Published\"}"), ADMIN).andExpect(status().isOk());
        as(get("/api/workflow/Project/" + late), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.workflow").value("Sign-off " + suffix)).andExpect(jsonPath("$.state").value("Draft"));
        as(post("/api/workflow/editor/" + first + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"Disabled\"}"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void theGuidedTablesWriteTheDefinition() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String leads = role("Leads " + suffix);
        String guided = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content("""
                {"workflow_name": "Guided %s", "document_type": "Project",
                 "steps": [{"step_name": "Draft", "kind": "Draft"}, {"step_name": "Review", "kind": "Review", "due": "2d"},
                           {"step_name": "Approved", "kind": "Final", "outcome": "Approved"}, {"step_name": "Rejected", "kind": "Final", "outcome": "Rejected"}],
                 "approvers": [{"step": "Review", "who": "role:%s"}],
                 "moves": [{"from_steps": "Draft", "action": "Submit", "to_step": "Review"},
                           {"from_steps": "Review", "action": "Approve", "to_step": "Approved"},
                           {"from_steps": "Review", "action": "Reject", "to_step": "Rejected", "needs_reason": true}]}
                """.formatted(suffix, leads)), ADMIN)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.editor").value("Guided"))
                .andExpect(jsonPath("$.route", containsString("Review: waits for one " + leads + " to decide within 2 days.")))
                .andExpect(jsonPath("$.definition", containsString("\"reason\" : true"))));
        as(get("/api/document/Workflow/" + guided), ADMIN).andExpect(jsonPath("$.editor").value("Guided"))
                .andExpect(jsonPath("$.steps[1].step_name").value("Review"));
        // The dropdowns come from one narrow read.
        as(get("/api/workflow/editor/options").param("document", "Project"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.document_types[*].name", org.hamcrest.Matchers.hasItem("Project")))
                .andExpect(jsonPath("$.document_types[*].name", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("User"))))
                .andExpect(jsonPath("$.roles", org.hamcrest.Matchers.hasItem("Leads " + suffix)))
                .andExpect(jsonPath("$.fields[*].fieldname", org.hamcrest.Matchers.hasItem("project_name")))
                .andExpect(jsonPath("$.rules.approvers").isArray());
        as(put("/api/document/Workflow/" + guided).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.workflow_version").value(1));
        // A published workflow's tables cannot change in place, from the form or REST; a copy is made instead.
        as(put("/api/document/Workflow/" + guided).contentType(MediaType.APPLICATION_JSON).content("""
                {"steps": [{"step_name": "Draft", "kind": "Draft"}, {"step_name": "Review", "kind": "Review", "due": "5d"},
                           {"step_name": "Approved", "kind": "Final", "outcome": "Approved"}, {"step_name": "Rejected", "kind": "Final", "outcome": "Rejected"}]}
                """), ADMIN).andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("cannot change")));
        as(put("/api/document/Workflow/" + guided).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Disabled\"}"), ADMIN)
                .andExpect(status().isOk());

        // JSON that fits becomes rows; JSON the tables cannot show stays JSON, and the reply says why.
        String json = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Json " + suffix, leads, ", \"reject_at\": 2"), null)), ADMIN)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.editor").value("JSON")));
        as(put("/api/document/Workflow/" + json).contentType(MediaType.APPLICATION_JSON).content("{\"editor\": \"Guided\"}"), ADMIN)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("ends after 2 rejections")));
        String fits = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Fits " + suffix, leads, ""), null)), ADMIN).andExpect(status().isCreated()));
        as(put("/api/document/Workflow/" + fits).contentType(MediaType.APPLICATION_JSON).content("{\"editor\": \"Guided\"}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.steps.length()").value(3)).andExpect(jsonPath("$.moves[0].action").value("Submit"));
    }

    @Test
    void anotherServersChangeIsReadWhenItsMessageArrives() throws Exception {
        String shipped = JsonPath.<List<String>>read(as(get("/api/document/Workflow").param("filters",
                "[[\"workflow_name\",\"=\",\"Purchase Approval\"],[\"status\",\"=\",\"Published\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id").getFirst();
        assertThat(inTenant(() -> catalog.forDocument("PurchaseRequest").isPresent())).isTrue();
        String table = db.table("Workflow");
        try {
            // Another server turned it off: this server still holds what it read until it is told.
            jdbc.update("UPDATE " + table + " SET status = ? WHERE id = ?", "Disabled", UUID.fromString(shipped));
            assertThat(inTenant(() -> catalog.forDocument("PurchaseRequest").isPresent())).isTrue();
            catalog.changedElsewhere(new com.baobab.core.siteevent.SiteEvent(WorkflowCatalog.TOPIC, TENANT, java.util.Map.of(), false, java.time.Instant.now()));
            assertThat(inTenant(() -> catalog.forDocument("PurchaseRequest").isEmpty())).isTrue();
        } finally {
            jdbc.update("UPDATE " + table + " SET status = ? WHERE id = ?", "Published", UUID.fromString(shipped));
            catalog.forget(TENANT);
        }
        assertThat(inTenant(() -> catalog.forDocument("PurchaseRequest").isPresent())).isTrue();
    }

    @Test
    void aShippedWorkflowGivesWayWhenDisabled() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String shipped = JsonPath.<List<String>>read(as(get("/api/document/Workflow").param("filters",
                "[[\"workflow_name\",\"=\",\"Purchase Approval\"],[\"status\",\"=\",\"Published\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id").getFirst();
        String mine = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON)
                .content(body(definition("Mine " + suffix, role("R " + suffix), "").replace("\"Project\"", "\"PurchaseRequest\""), null)), ADMIN)
                .andExpect(status().isCreated()));
        as(put("/api/document/Workflow/" + mine).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isConflict());
        // A shipped workflow can only be turned off and on.
        as(put("/api/document/Workflow/" + shipped).contentType(MediaType.APPLICATION_JSON).content(body("{\"workflow\": \"x\", \"document\": \"PurchaseRequest\"}", null)), ADMIN)
                .andExpect(status().isBadRequest());
        as(put("/api/document/Workflow/" + shipped).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Disabled\"}"), ADMIN).andExpect(status().isOk());
        as(put("/api/document/Workflow/" + mine).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN).andExpect(status().isOk());
        as(put("/api/document/Workflow/" + mine).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Disabled\"}"), ADMIN).andExpect(status().isOk());
        as(put("/api/document/Workflow/" + shipped).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void theBuilderCompilesUnsavedTablesWithEachMovesMeaning() throws Exception {
        String tables = "{\"workflow_name\": \"Builder\", \"document_type\": \"Project\","
                + "\"steps\": [{\"step_name\": \"Draft\", \"kind\": \"Draft\"}, {\"step_name\": \"Review\", \"kind\": \"Review\"},"
                + "{\"step_name\": \"Corrections\", \"kind\": \"Corrections\"}, {\"step_name\": \"Approved\", \"kind\": \"Final\", \"outcome\": \"Approved\"},"
                + "{\"step_name\": \"Rejected\", \"kind\": \"Final\", \"outcome\": \"Rejected\"}],"
                + "\"approvers\": [{\"step\": \"Review\", \"who\": \"role:Project Lead\", \"how_many\": \"1\"}],"
                + "\"moves\": [{\"from_steps\": [\"Draft\"], \"to_step\": \"Review\", \"action\": \"Submit\"},"
                + "{\"from_steps\": [\"Review\"], \"to_step\": \"Approved\", \"action\": \"Approve\"},"
                + "{\"from_steps\": [\"Review\"], \"to_step\": \"Corrections\", \"action\": \"Return\", \"needs_reason\": 1},"
                + "{\"from_steps\": [\"Corrections\"], \"to_step\": \"Review\", \"action\": \"Resubmit\"},"
                + "{\"from_steps\": [\"Review\"], \"to_step\": \"Rejected\", \"action\": \"Reject\", \"needs_reason\": 1}]}";
        as(post("/api/workflow/editor/compile").contentType(MediaType.APPLICATION_JSON).content(tables), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problems").isEmpty())
                .andExpect(jsonPath("$.definition.states.length()").value(5))
                .andExpect(jsonPath("$.lines[?(@.action == 'Approve')].decision").value(org.hamcrest.Matchers.hasItem("approve")))
                .andExpect(jsonPath("$.lines[?(@.action == 'Return')].decision").value(org.hamcrest.Matchers.hasItem("return")))
                .andExpect(jsonPath("$.lines[?(@.action == 'Reject')].decision").value(org.hamcrest.Matchers.hasItem("reject")));
        // A definition alone is read for drawing, as for a shipped workflow.
        String given = "{\"definition\": " + definition("Drawn", "Project Lead", "") + "}";
        as(post("/api/workflow/editor/compile").contentType(MediaType.APPLICATION_JSON).content(given), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.problems").isEmpty())
                .andExpect(jsonPath("$.lines[?(@.action == 'Submit')].decision").value(org.hamcrest.Matchers.hasItem("move")));
        // A broken table comes back as problems, not an error.
        String broken = tables.replace("\"to_step\": \"Approved\"", "\"to_step\": \"Nowhere\"");
        as(post("/api/workflow/editor/compile").contentType(MediaType.APPLICATION_JSON).content(broken), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.problems").isNotEmpty());
        // A step without approvers yet is still drawn, with its moves, while it is being built.
        String unfinished = tables.replace("[{\"step\": \"Review\", \"who\": \"role:Project Lead\", \"how_many\": \"1\"}]", "[]");
        as(post("/api/workflow/editor/compile").contentType(MediaType.APPLICATION_JSON).content(unfinished), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.problems").isNotEmpty())
                .andExpect(jsonPath("$.lines[?(@.action == 'Reject')].decision").value(org.hamcrest.Matchers.hasItem("reject")))
                .andExpect(jsonPath("$.lines[?(@.action == 'Return')].decision").value(org.hamcrest.Matchers.hasItem("return")));

        // Switching a JSON workflow to the guided editor fills its tables from the definition.
        as(post("/api/workflow/editor/tables").contentType(MediaType.APPLICATION_JSON).content(given), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.unsupported").isEmpty())
                .andExpect(jsonPath("$.steps").isNotEmpty())
                .andExpect(jsonPath("$.moves[?(@.action == 'Submit')]").exists());
    }

    @Test
    void settingUpNeedsTheWorkflowActionAndADocumentThatAllowsIt() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String designers = role("Designers " + suffix);
        grant(designers, "Workflow", "\"has_read\": true, \"has_write\": true, \"has_create\": true, \"has_delete\": true");
        grant(designers, "Project", "\"has_read\": true");
        String designer = user("designer-" + suffix, designers);
        String draft = body("{\"workflow\": \"Try " + suffix + "\", \"document\": \"Project\"}", null);
        as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content(draft), designer).andExpect(status().isForbidden());

        String setters = role("Workflow setters " + suffix);
        grant(setters, "Workflow", "\"has_read\": true, \"has_write\": true, \"has_create\": true, \"has_delete\": true");
        grant(setters, "Project", "\"has_read\": true, \"actions\": \"workflow\"");
        String setter = user("setter-" + suffix, setters);
        String made = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content(draft), setter).andExpect(status().isCreated()));
        as(delete("/api/document/Workflow/" + made), setter).andExpect(status().isNoContent());

        // The framework's own documents do not take workflows.
        as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON)
                .content(body("{\"workflow\": \"Users " + suffix + "\", \"document\": \"User\"}", null)), ADMIN)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("does not allow workflows")));
    }

    @Test
    void aRecordEditedIntoAWorkflowStartsItAndNeverSetsItsOwnState() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String reviewers = role("Big reviewers " + suffix);
        String big = "Big " + suffix;
        String definition = definition("Big only " + suffix, reviewers, "")
                .replace("\"states\":", "\"applies_when\": [[\"project_name\", \"=\", \"" + big + "\"]], \"states\":");
        String workflow = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content(body(definition, null)), ADMIN)
                .andExpect(status().isCreated()));
        as(put("/api/document/Workflow/" + workflow).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Published\"}"), ADMIN)
                .andExpect(status().isOk());
        try {
            String small = id(as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"project_name\": \"Small " + suffix + "\"}"), ADMIN).andExpect(status().isCreated()));
            // Outside the workflow, its state cannot be set by hand...
            as(put("/api/document/Project/" + small).contentType(MediaType.APPLICATION_JSON).content("{\"workflow_state\": \"Approved\"}"), ADMIN)
                    .andExpect(status().isUnprocessableContent());
            // ...and an edit that makes it match starts the workflow at its first step, whatever state it asks for.
            as(put("/api/document/Project/" + small).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"project_name\": \"" + big + "\", \"workflow_state\": \"Approved\"}"), ADMIN).andExpect(status().isOk());
            as(get("/api/document/Project/" + small), ADMIN).andExpect(jsonPath("$.workflow_state").value("Draft"));
            as(get("/api/workflow/Project/" + small), ADMIN).andExpect(jsonPath("$.state").value("Draft"));

            // A deleted draft takes its workflow with it.
            org.junit.jupiter.api.Assertions.assertTrue(inTenant(() -> store.instance("Project", small).isPresent()));
            as(delete("/api/document/Project/" + small), ADMIN).andExpect(status().isNoContent());
            org.junit.jupiter.api.Assertions.assertTrue(inTenant(() -> store.instance("Project", small).isEmpty()));

            // The route preview needs read access to the document.
            String outsider = user("outsider-" + suffix, role("Outsiders " + suffix));
            as(post("/api/workflow/Project/preview").contentType(MediaType.APPLICATION_JSON).content("{}"), outsider)
                    .andExpect(status().is4xxClientError());
        } finally {
            as(put("/api/document/Workflow/" + workflow).contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"Disabled\"}"), ADMIN);
        }
    }

    @Test
    void aChangedDuplicateOfAShippedWorkflowStaysPublished() throws Exception {
        String shipped = JsonPath.<List<String>>read(as(get("/api/document/Workflow").param("filters",
                "[[\"workflow_name\",\"=\",\"Purchase Approval\"],[\"status\",\"=\",\"Published\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id").getFirst();
        String file = JsonPath.read(as(get("/api/document/Workflow/" + shipped), ADMIN).andReturn().getResponse().getContentAsString(), "$.definition");
        String changed = file.replace("Manager, then two of the committee above 1,000", "Changed in Desk");
        org.junit.jupiter.api.Assertions.assertNotEquals(file, changed);
        String mine = id(as(post("/api/document/Workflow").contentType(MediaType.APPLICATION_JSON).content(body(changed, null)), ADMIN)
                .andExpect(status().isCreated()));
        as(post("/api/workflow/editor/" + mine + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"Published\", \"replace\": true}"), ADMIN).andExpect(status().isOk());
        try {
            // Reading the workflows again compares the shipped file with its own versions only, not with the workspace's.
            as(get("/api/workflow/definitions/PurchaseRequest"), ADMIN).andExpect(status().isOk());
            as(get("/api/document/Workflow/" + mine), ADMIN).andExpect(jsonPath("$.status").value("Published"));
            as(get("/api/document/Workflow").param("filters",
                    "[[\"workflow_name\",\"=\",\"Purchase Approval\"],[\"status\",\"=\",\"Published\"]]"), ADMIN)
                    .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(mine));
        } finally {
            as(post("/api/workflow/editor/" + shipped + "/status").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\": \"Published\", \"replace\": true}"), ADMIN);
        }
    }

    private static boolean inTenant(java.util.function.Supplier<Boolean> check) {
        return com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(TENANT), check);
    }

    private String id(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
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

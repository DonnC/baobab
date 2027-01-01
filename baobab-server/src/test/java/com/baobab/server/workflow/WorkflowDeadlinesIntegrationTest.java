package com.baobab.server.workflow;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Deadlines, holds, reassignment, delegation and the maker's manager, on the test app's Purchase Approval: Manager
 * Approval is due in 2 days with a reminder 4 hours before, tells the committee and escalates to the maker's manager when
 * overdue; Committee rejects itself after 3 days.
 */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkflowDeadlinesIntegrationTest {
    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String TYPE = "PurchaseRequest";

    @Autowired private MockMvc mvc;
    @Autowired private WorkflowTimers timers;
    @MockitoSpyBean private WorkflowEngine engine;
    /** When set, the next overdue handling fails once, as a failing hook or a stopped server would. */
    private final AtomicBoolean failNextOverdue = new AtomicBoolean();

    private String suffix;
    private String purchaser;
    private String maker;
    private String boss;
    private String manager;
    private String managerId;
    private String bossId;

    @BeforeEach
    void people() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        purchaser = role("Purchaser " + suffix);
        grant(purchaser, TYPE, "\"has_read\": true, \"has_write\": true, \"has_create\": true, \"has_delete\": true");
        String nobody = role("Nobody " + suffix);
        grant(nobody, TYPE, "\"has_read\": true");
        bossId = userId("boss-" + suffix, nobody, null);
        boss = "boss-" + suffix + "@example.org";
        userId("maker-" + suffix, purchaser, bossId);
        maker = "maker-" + suffix + "@example.org";
        managerId = userId("manager-" + suffix, roleNamed("Purchase Manager"), bossId);
        manager = "manager-" + suffix + "@example.org";
        userId("member-a-" + suffix, roleNamed("Purchase Committee"), null);
        userId("member-b-" + suffix, roleNamed("Purchase Committee"), null);
    }

    @Test
    void overdueStepsRemindEscalateToTheMakersManagerAndTimeOut() throws Exception {
        String name = create("Servers", 5000);
        act(name, "Submit", null, maker).andExpect(jsonPath("$.state").value("Manager Approval"));
        Instant start = Instant.now();

        run(start.plus(Duration.ofHours(45)));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[*].decision", hasItem("remind")));
        as(get("/api/workflow/pending"), boss).andExpect(jsonPath("$[*].name", not(hasItem(name))));

        run(start.plus(Duration.ofDays(2)).plusSeconds(60));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[*].decision", hasItem("overdue")))
                .andExpect(jsonPath("$.steps[0].decisions[*].decision", hasItem("late")))
                .andExpect(jsonPath("$.steps[0].decisions[*].decision", hasItem("escalate")));
        // Escalated to the maker's manager, who can open it and decide alone; nothing is sent twice.
        as(get("/api/workflow/pending"), boss).andExpect(jsonPath("$[*].name", hasItem(name)));
        stateOf(name, boss).andExpect(jsonPath("$.my_part").value("approver"));
        int again = run(start.plus(Duration.ofDays(2)).plusSeconds(120));
        act(name, "Approve", null, boss).andExpect(jsonPath("$.state").value("Committee"));

        // Committee rejects itself after 3 days, recorded as the system with the reason.
        run(Instant.now().plus(Duration.ofDays(3)).plusSeconds(60));
        stateOf(name, maker).andExpect(jsonPath("$.state").value("Rejected")).andExpect(jsonPath("$.outcome").value("rejected"));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[?(@.decision == 'reject')].by", contains("system")))
                .andExpect(jsonPath("$.steps[0].decisions[?(@.decision == 'reject')].reason", contains("No decision within 3d")));
        assertEquals(0, again, "a handled step is not handled again");
        for (String event : List.of("baobab.workflow.waiting", "baobab.workflow.reminder", "baobab.workflow.overdue",
                "baobab.workflow.late", "baobab.workflow.escalated", "baobab.workflow.rejected"))
            as(get("/api/document/Notification").param("filters", "[[\"event\",\"=\",\"" + event + "\"],[\"reference_name\",\"=\",\"" + name + "\"]]"), ADMIN)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()", Matchers.greaterThan(0)));
    }

    @Test
    void myApprovalsFiltersAndManagersFindHeldWork() throws Exception {
        String desks = create("Desks " + suffix, 700);
        String lamps = create("Lamps " + suffix, 80);
        act(desks, "Submit", null, maker).andExpect(status().isOk());
        act(lamps, "Submit", null, maker).andExpect(status().isOk());

        as(get("/api/workflow/pending").param("q", "desks " + suffix), manager)
                .andExpect(jsonPath("$[*].name", contains(desks)))
                .andExpect(jsonPath("$[0].summary.*", Matchers.hasSize(2)));
        // A linked record the approver may not read leaves only its value out; the list still shows.
        String chairs = JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"Chairs " + suffix + "\", \"amount\": 300, \"cost_centre\": \"" + purchaser + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        act(chairs, "Submit", null, ADMIN).andExpect(status().isOk());
        as(get("/api/workflow/pending").param("q", "chairs " + suffix), manager).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains(chairs)))
                .andExpect(jsonPath("$[0].summary['Cost Centre']").doesNotExist());
        as(get("/api/workflow/pending").param("state", "Committee").param("q", suffix), manager).andExpect(jsonPath("$").isEmpty());
        as(get("/api/workflow/pending").param("state", "Manager Approval").param("q", suffix), manager).andExpect(jsonPath("$.length()").value(3));

        act(desks, "Hold", "Waiting for quotes", ADMIN).andExpect(status().isOk());
        as(get("/api/workflow/requests").param("problem", "held").param("document", TYPE), ADMIN)
                .andExpect(jsonPath("$[*].name", hasItem(desks))).andExpect(jsonPath("$[*].name", not(hasItem(lamps))))
                .andExpect(jsonPath("$[?(@.name == '" + desks + "')].held", contains("Waiting for quotes")));
        as(get("/api/workflow/requests").param("document", TYPE), ADMIN)
                .andExpect(jsonPath("$[?(@.name == '" + lamps + "')].waiting_for", contains("Purchase Manager")))
                .andExpect(jsonPath("$[?(@.name == '" + lamps + "')].no_approver", contains(false)));
        as(get("/api/workflow/requests").param("problem", "no_approver").param("document", TYPE), ADMIN)
                .andExpect(jsonPath("$[*].name", not(hasItem(lamps))));
        // Someone who does not manage the document's workflows sees none of it.
        as(get("/api/workflow/requests"), manager).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        as(get("/api/workflow/requests").param("problem", "stuck"), ADMIN).andExpect(status().is4xxClientError());
    }

    @Test
    void aFailedOverdueIsTriedAgainOnTheNextRun() throws Exception {
        Mockito.doAnswer(call -> {
            if (failNextOverdue.getAndSet(false)) throw new IllegalStateException("A hook failed");
            return call.callRealMethod();
        }).when(engine).overdue(ArgumentMatchers.anyString());
        String name = create("Chairs", 5000);
        act(name, "Submit", null, maker).andExpect(jsonPath("$.state").value("Manager Approval"));
        Instant start = Instant.now();

        failNextOverdue.set(true);
        run(start.plus(Duration.ofDays(2)).plusSeconds(60));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[*].decision", not(hasItem("overdue"))));
        // The failed attempt left nothing behind, so the next run handles it, once.
        run(start.plus(Duration.ofDays(2)).plusSeconds(120));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[?(@.decision == 'overdue')]", Matchers.hasSize(1)));
    }

    @Test
    void aRequestKeyBelongsToOneRequestAndBulkSkipsWhatMovedOn() throws Exception {
        String first = create("Lamps", 100);
        String second = create("Rugs", 100);
        as(post("/api/workflow/" + TYPE + "/" + first + "/actions").header("Idempotency-Key", "k-" + suffix)
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\": \"Submit\"}"), maker).andExpect(status().isOk());
        // The same key again is a repeat: it reports the first result and does nothing more.
        as(post("/api/workflow/" + TYPE + "/" + first + "/actions").header("Idempotency-Key", "k-" + suffix)
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\": \"Submit\"}"), maker)
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Already done.")).andExpect(jsonPath("$.state").value("Manager Approval"));
        // The same key for another record is refused, not reported as done.
        as(post("/api/workflow/" + TYPE + "/" + second + "/actions").header("Idempotency-Key", "k-" + suffix)
                .contentType(MediaType.APPLICATION_JSON).content("{\"action\": \"Submit\"}"), maker).andExpect(status().is4xxClientError());

        // Bulk: a record whose step is not the one the caller saw is skipped; Hold is never done in bulk.
        List<String> seen = JsonPath.read(as(get("/api/workflow/pending").param("document", TYPE), manager).andReturn().getResponse().getContentAsString(),
                "$[?(@.name == '" + first + "')].step");
        String step = seen.getFirst();
        int before = JsonPath.read(as(get("/api/workflow/pending/count"), manager).andReturn().getResponse().getContentAsString(), "$.count");
        as(post("/api/workflow/actions").contentType(MediaType.APPLICATION_JSON).content("{\"document_type\": \"" + TYPE
                + "\", \"steps\": {\"" + first + "\": \"not-" + step + "\"}, \"action\": \"Approve\"}"), manager)
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].ok").value(false)).andExpect(jsonPath("$[0].message").value(Matchers.containsString("moved on")));
        as(post("/api/workflow/actions").contentType(MediaType.APPLICATION_JSON).content("{\"document_type\": \"" + TYPE
                + "\", \"steps\": {\"" + first + "\": \"" + step + "\"}, \"action\": \"Approve\"}"), manager)
                .andExpect(jsonPath("$[0].ok").value(true));
        // The badge is cached per person, but keyed by the workflow change count, so it drops at once.
        as(get("/api/workflow/pending/count"), manager).andExpect(jsonPath("$.count").value(before - 1));
        as(post("/api/workflow/actions").contentType(MediaType.APPLICATION_JSON).content("{\"document_type\": \"" + TYPE
                + "\", \"names\": [\"" + first + "\"], \"action\": \"Hold\", \"reason\": \"x\"}"), ADMIN).andExpect(status().is4xxClientError());
        as(get("/api/workflow/pending/count"), manager).andExpect(jsonPath("$.more").value(false));
    }

    @Test
    void aWaitingApproversSuperiorReassignsOnlyToTheirTeam() throws Exception {
        String name = create("Chairs " + suffix, 60);
        act(name, "Submit", null, maker).andExpect(status().isOk());
        // The boss leads a waiting approver, so may reassign, but not hold; the approver themselves may do neither.
        stateOf(name, boss).andExpect(jsonPath("$.manage", contains("Reassign")));
        stateOf(name, manager).andExpect(jsonPath("$.manage").isEmpty());
        userId("outsider-" + suffix, role("Outsider " + suffix), null);
        reassign(name, "outsider-" + suffix + "@example.org", "Away today", boss).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail", containsString("not in your team")));
        String helper = "helper-" + suffix + "@example.org";
        userId("helper-" + suffix, role("Helper " + suffix), bossId);
        // The Reassign list offers only the boss's team, without needing to read Users; the approver gets nobody.
        String choices = "/api/workflow/" + TYPE + "/" + name + "/reassign-to";
        as(get(choices), boss).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", hasItem(helper)))
                .andExpect(jsonPath("$.items[*].id", Matchers.not(hasItem("outsider-" + suffix + "@example.org"))));
        as(get(choices).param("q", "nobody-matches-" + suffix), boss).andExpect(jsonPath("$.items").isEmpty());
        as(get(choices), manager).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        as(get(choices).param("q", "outsider-" + suffix), ADMIN).andExpect(jsonPath("$.items[*].id", hasItem("outsider-" + suffix + "@example.org")));
        reassign(name, helper, "Away today", boss).andExpect(status().isOk());
        as(get("/api/workflow/pending"), helper).andExpect(jsonPath("$[*].name", hasItem(name)));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[*].decision", hasItem("reassign")));
        as(get("/api/document/Notification").param("filters", "[[\"event\",\"=\",\"baobab.workflow.reassigned\"],[\"reference_name\",\"=\",\"" + name + "\"]]"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()", Matchers.greaterThan(0)));
    }

    @Test
    void aManagerHoldsReleasesAndReassignsAStep() throws Exception {
        String name = create("Pens", 50);
        act(name, "Submit", null, maker);
        stateOf(name, ADMIN).andExpect(jsonPath("$.manage", contains("Hold", "Reassign")));
        stateOf(name, manager).andExpect(jsonPath("$.manage").isEmpty());
        act(name, "Hold", null, manager).andExpect(status().isForbidden());
        act(name, "Hold", null, ADMIN).andExpect(status().isUnprocessableContent());
        act(name, "Hold", "Waiting for the budget", ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.moved").value(false));
        stateOf(name, manager).andExpect(jsonPath("$.actions").isEmpty()).andExpect(jsonPath("$.why", startsWith("On hold")))
                .andExpect(jsonPath("$.held.reason").value("Waiting for the budget"));
        stateOf(name, ADMIN).andExpect(jsonPath("$.manage", contains("Release")));
        act(name, "Approve", null, manager).andExpect(status().isForbidden());
        act(name, "Release", null, ADMIN).andExpect(status().isOk());

        String standIn = "stand-in-" + suffix + "@example.org";
        userId("stand-in-" + suffix, role("Stand-in " + suffix), null);
        reassign(name, maker, "The manager is away").andExpect(status().isForbidden());
        // Someone who has left cannot be given the decision.
        String goneId = userId("gone-" + suffix, role("Gone " + suffix), null);
        disable(goneId);
        as(get("/api/core/document/User/options").param("q", "gone-" + suffix).param("limit", "100"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].id", not(hasItem(goneId))));
        reassign(name, "gone-" + suffix + "@example.org", "The manager is away").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail", containsString("not an active user")));
        reassign(name, standIn, "The manager is away").andExpect(status().isOk());
        // The form says who the step now waits for, the reassigned person included.
        stateOf(name, ADMIN).andExpect(jsonPath("$.needed[0].who", containsString("stand-in-" + suffix + " also counts")));
        as(get("/api/workflow/pending"), standIn).andExpect(jsonPath("$[*].name", hasItem(name)));
        act(name, "Approve", null, standIn).andExpect(jsonPath("$.state").value("Approved"));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[*].decision", contains("hold", "release", "reassign", "approve")));
        // A person who has left cannot decide, by any route.
        String pads = create("Pads " + suffix, 20);
        act(pads, "Submit", null, maker);
        disable(managerId);
        stateOf(pads, manager).andExpect(jsonPath("$.actions").isEmpty()).andExpect(jsonPath("$.why").value("Your account is disabled, so you cannot decide."));
        act(pads, "Approve", null, manager).andExpect(status().isForbidden());
    }

    private void disable(String userId) throws Exception {
        as(MockMvcRequestBuilders.put("/api/document/User/" + userId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\": false}"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void aDelegateDecidesForTheManagerAndIsRecordedAsActingForThem() throws Exception {
        String deputyId = userId("deputy-" + suffix, role("Deputy " + suffix), null);
        String deputy = "deputy-" + suffix + "@example.org";
        grant(purchaser, "WorkflowDelegation", "\"has_read\": true, \"has_write\": true, \"has_create\": true");
        // The maker may delegate only their own approvals.
        delegate(managerId, deputyId, maker).andExpect(status().isForbidden());
        delegate(managerId, deputyId, ADMIN).andExpect(status().isCreated())
                .andExpect(jsonPath("$.title", Matchers.containsString(" for ")));

        String name = create("Paper", 40);
        act(name, "Submit", null, maker);
        as(get("/api/document/" + TYPE + "/" + name), deputy).andExpect(status().isOk());
        as(get("/api/workflow/pending"), deputy).andExpect(jsonPath("$[*].name", hasItem(name)));
        stateOf(name, deputy).andExpect(jsonPath("$.my_part").value("delegate")).andExpect(jsonPath("$.on_behalf_of").value(manager));
        act(name, "Approve", null, deputy).andExpect(jsonPath("$.state").value("Approved"));
        journey(name).andExpect(jsonPath("$.steps[0].decisions[0].by").value(manager))
                .andExpect(jsonPath("$.steps[0].decisions[0].acted_by").exists());
        as(get("/api/workflow/pending"), deputy).andExpect(jsonPath("$[*].name", not(hasItem(name))));
    }

    private int run(Instant at) {
        AtomicInteger handled = new AtomicInteger();
        TenantContext.runAs(TenantContext.system(TENANT), () -> handled.set(timers.run(at)));
        return handled.get();
    }

    private ResultActions reassign(String name, String to, String reason) throws Exception {
        return reassign(name, to, reason, ADMIN);
    }

    private ResultActions reassign(String name, String to, String reason, String actor) throws Exception {
        return as(post("/api/workflow/" + TYPE + "/" + name + "/actions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"Reassign\", \"to\": \"" + to + "\", \"reason\": \"" + reason + "\"}"), actor);
    }

    private ResultActions delegate(String from, String to, String actor) throws Exception {
        LocalDate today = LocalDate.now();
        return as(post("/api/document/WorkflowDelegation").contentType(MediaType.APPLICATION_JSON).content("{\"delegator\": \"" + from
                + "\", \"delegate\": \"" + to + "\", \"starts_on\": \"" + today + "\", \"ends_on\": \"" + today.plusDays(5)
                + "\", \"reason\": \"Leave\", \"enabled\": true}"), actor);
    }

    private ResultActions journey(String name) throws Exception {
        return as(get("/api/workflow/" + TYPE + "/" + name + "/journey"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void everyoneOpensTheWorkflowsHome() throws Exception {
        as(get("/api/system/apps/workflows/home"), maker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.title").value("Workflows"))
                .andExpect(jsonPath("$.page.blocks[?(@.id == 'my_approvals')]").exists());
    }

    private String create(String title, int amount) throws Exception {
        return JsonPath.read(as(post("/api/document/" + TYPE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"" + title + "\", \"amount\": " + amount + "}"), maker)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
    }

    private ResultActions stateOf(String name, String actor) throws Exception {
        return as(get("/api/workflow/" + TYPE + "/" + name), actor).andExpect(status().isOk());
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

    private String userId(String prefix, String roleId, String reportsTo) throws Exception {
        String email = prefix + "@example.org";
        return JsonPath.read(as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + email + "\", \"first_name\": \"" + prefix + "\", \"primary_role\": \"" + roleId + "\""
                        + (reportsTo == null ? "" : ", \"reports_to\": \"" + reportsTo + "\"") + "}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}

package com.baobab.server.relations;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabCan;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** People who hold a part in one record (activator, reviewer, auditor) may do that part's actions on it, and only on it. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RecordRelationsIntegrationTest.Guarded.class)
class RecordRelationsIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String PURCHASES = "PurchaseRequest";

    @Autowired MockMvc mvc;
    @Autowired Guarded.Activation activation;

    private String suffix;

    /** An app service guarded by {@code @BaobabCan}, as an app would write it. */
    @TestConfiguration
    static class Guarded {
        static class Activation {
            @BaobabCan(document = "Project", action = "activate", record = "#project")
            public String activate(String project) {
                return "activated " + project;
            }
        }

        @Bean
        Activation activation() {
            return new Activation();
        }
    }

    @BeforeEach
    void names() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void anActivatorWithNoRoleRightsActivatesTheirProjectOnly() throws Exception {
        String nobody = user("activator", role("No rights", "Project", "\"has_read\": false"));
        String mine = project("Mine"), other = project("Other");
        system(() -> Baobab.sharing().share(record("Project", mine), RecordGrant.user(nobody).as("activator")));

        // The relation opens this record, and lists and counts show just it.
        as(get("/api/document/Project/" + mine), nobody).andExpect(status().isOk());
        as(get("/api/document/Project").param("limit", "50"), nobody).andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "1")).andExpect(jsonPath("$[0].name").value(mine));
        as(get("/api/document/Project/" + other), nobody).andExpect(status().is4xxClientError());

        call(mine, nobody).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Active"));
        call(other, nobody).andExpect(status().is4xxClientError());
        // A relation never gives editing or deleting.
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/Project/" + mine)
                .contentType(MediaType.APPLICATION_JSON).content("{\"description\": \"changed\"}"), nobody).andExpect(status().is4xxClientError());
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/document/Project/" + mine), nobody)
                .andExpect(status().is4xxClientError());

        // The same check guards app code with @BaobabCan.
        assertThat(signedInAs(nobody, () -> activation.activate(mine))).isEqualTo("activated " + mine);
        assertThatThrownBy(() -> signedInAs(nobody, () -> activation.activate(other))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void whatAReviewerAndAnAuditorMayDoFollowsTheWorkflow() throws Exception {
        String maker = user("maker", role("Purchaser", PURCHASES, "\"has_read\": true, \"has_write\": true, \"has_create\": true"));
        String manager = user("manager", roleNamed("Purchase Manager"));
        String reviewer = user("reviewer", role("Nothing", PURCHASES, "\"has_read\": false"));
        String request = JsonPath.read(as(post("/api/document/" + PURCHASES).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"Chairs " + suffix + "\", \"amount\": 100}"), maker)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        system(() -> Baobab.sharing().share(record(PURCHASES, request), RecordGrant.user(reviewer).as("reviewer")));

        assertThat(can(reviewer, request, "comment")).isTrue();
        assertThat(can(reviewer, request, "endorse")).isFalse();
        act(request, "Submit", maker);
        assertThat(can(reviewer, request, "endorse")).isTrue();
        assertThat(can(reviewer, request, "audit")).isFalse();

        // Once they have reviewed, they audit instead: one move, kept apart from any plain share.
        system(() -> Baobab.sharing().moveRelation(record(PURCHASES, request), reviewer, "reviewer", "auditor"));
        assertThat(system(() -> Baobab.sharing().stopSharingWithUser(record(PURCHASES, request), reviewer))).isFalse();
        assertThat(can(reviewer, request, "endorse")).isFalse();
        act(request, "Approve", manager);
        assertThat(can(reviewer, request, "audit")).isTrue();
        assertThat(signedInAs(reviewer, () -> Baobab.sharing().myRelations(record(PURCHASES, request)))).containsExactly("auditor");
        // Final states give reviewers nothing, and nobody gets write from a relation.
        assertThat(can(reviewer, request, "comment")).isFalse();
        assertThat(can(reviewer, request, "WRITE")).isFalse();
    }

    @Test
    void onlyDeclaredRelationsCanBeGiven() throws Exception {
        String someone = user("someone", role("Any", "Project", "\"has_read\": true"));
        String project = project("Undeclared");
        assertThatThrownBy(() -> system(() -> Baobab.sharing().share(record("Project", project), RecordGrant.user(someone).as("approver"))))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("Declare it in baobab/relations/Project.relations.json");
    }

    private boolean can(String user, String request, String action) {
        return signedInAs(user, () -> Baobab.can(record(PURCHASES, request), action));
    }

    private static BaobabDocument record(String type, String name) {
        return system(() -> Baobab.get(type, name).orElseThrow());
    }

    private static <T> T system(Callable<T> work) {
        return TenantContext.callAs(new TenantExecution("default", ADMIN, Set.of(), false), () -> Baobab.asSystem(() -> {
            try {
                return work.call();
            } catch (RuntimeException exception) {
                throw exception;
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }));
    }

    private static <T> T signedInAs(String user, Callable<T> work) {
        var context = SecurityContextHolder.createEmptyContext();
        var auth = new TestingAuthenticationToken(user, "n/a");
        auth.setAuthenticated(true);
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(new TenantExecution("default", user, Set.of(), false), () -> {
                try {
                    return work.call();
                } catch (RuntimeException exception) {
                    throw exception;
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private ResultActions call(String project, String actor) throws Exception {
        return as(post("/api/document/Project/" + project + "/method/activateFromDesk").contentType(MediaType.APPLICATION_JSON).content("{}"), actor);
    }

    private void act(String request, String action, String actor) throws Exception {
        as(post("/api/workflow/" + PURCHASES + "/" + request + "/actions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"" + action + "\"}"), actor).andExpect(status().isOk());
    }

    private String project(String label) throws Exception {
        return JsonPath.read(as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON)
                .content("{\"project_name\": \"" + label + " " + suffix + "\", \"status\": \"Draft\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
    }

    private String role(String label, String type, String rights) throws Exception {
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + label + " " + suffix + "\"}"), ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"" + type + "\", " + rights + "}"), ADMIN).andExpect(status().isCreated());
        return role;
    }

    private String roleNamed(String name) throws Exception {
        List<String> found = JsonPath.read(as(get("/api/document/Role").param("filters", "[[\"role_name\",\"=\",\"" + name + "\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id");
        if (!found.isEmpty()) return found.getFirst();
        return JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{\"role_name\": \"" + name + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String user(String label, String role) throws Exception {
        String email = label + "-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\", \"first_name\": \"" + label
                + "\", \"primary_role\": \"" + role + "\"}"), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}

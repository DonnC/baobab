package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import com.baobab.server.config.AppRoleBootstrapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Document actions are permissions roles hold, and apps ship roles that hold them. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabDocumentActionIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private MockMvc mockMvc;
    @Autowired private AppRoleBootstrapper appRoles;

    @Test
    void onlyRolesHoldingADocumentActionMayRunIt() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerkRole = createRole("Project Clerk " + suffix);
        grant(clerkRole, "\"document_type\": \"Project\", \"has_read\": true, \"has_write\": true");
        String clerk = createUser("clerk-" + suffix, clerkRole);
        String leadRole = roleId("Project Lead");
        String lead = createUser("lead-" + suffix, leadRole);

        String project = JsonPath.read(as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON)
                .content("{\"project_name\": \"Rollout " + suffix + "\", \"status\": \"Draft\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");

        as(get("/api/core/document/Project/actions"), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.method == 'activateFromDesk')].permission", hasItem("activate")))
                .andExpect(jsonPath("$[?(@.method == 'activateFromDesk')].custom", hasItem(true)))
                .andExpect(jsonPath("$[?(@.method == 'activateFromDesk')].allowed", hasItem(false)));
        as(post("/api/document/Project/" + project + "/method/activateFromDesk")
                .contentType(MediaType.APPLICATION_JSON).content("{}"), clerk)
                .andExpect(status().isForbidden());

        // Developers try every action they build.
        as(get("/api/core/document/Project/actions"), "developer@baobab.local")
                .andExpect(jsonPath("$[?(@.method == 'activateFromDesk')].allowed", hasItem(true)));

        as(get("/api/core/document/Project/actions"), lead)
                .andExpect(jsonPath("$[?(@.method == 'activateFromDesk')].allowed", hasItem(true)));
        as(post("/api/document/Project/" + project + "/method/activateFromDesk")
                .contentType(MediaType.APPLICATION_JSON).content("{}"), lead)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("Active"));
    }

    @Test
    void aShippedRoleIsAddedOnceAndAdministratorChangesAreKept() throws Exception {
        String leadRole = roleId("Project Lead");
        String rules = as(get("/api/document/RolePermission?limit=100&role=" + leadRole), ADMIN)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> projectRules = JsonPath.read(rules, "$[?(@.document_type == 'Project')].name");
        assertThat(projectRules).hasSize(1);
        assertThat(JsonPath.<List<Object>>read(rules, "$[?(@.document_type == 'Project')].actions")).containsExactly("activate");
        int count = JsonPath.<List<Object>>read(rules, "$[*]").size();

        // An administrator takes activation away in Desk; restarting must not give it back.
        as(put("/api/document/RolePermission/" + projectRules.get(0)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"actions\": \"\"}"), ADMIN).andExpect(status().isOk());
        appRoles.run(null);

        String after = as(get("/api/document/RolePermission?limit=100&role=" + leadRole), ADMIN)
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Object>>read(after, "$[*]")).hasSize(count);
        assertThat(JsonPath.<List<Object>>read(after, "$[?(@.document_type == 'Project')].actions"))
                .allSatisfy(actions -> assertThat(actions == null ? "" : actions.toString()).isBlank());
    }

    @Test
    void anUpgradeGivesExistingRulesTheActionsTheAppNewlyShipsButNotOnesTakenAway() throws Exception {
        String leadRole = roleId("Project Lead");
        String rules = as(get("/api/document/RolePermission?limit=100&role=" + leadRole), ADMIN)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String rule = JsonPath.<List<String>>read(rules, "$[?(@.document_type == 'Project')].name").get(0);

        // A rule from before apps recorded what they shipped, as an administrator once made it in Desk.
        as(put("/api/document/RolePermission/" + rule).contentType(MediaType.APPLICATION_JSON)
                .content("{\"actions\": \"\", \"shipped_actions\": \"\"}"), ADMIN).andExpect(status().isOk());
        appRoles.run(null);
        as(get("/api/document/RolePermission/" + rule), ADMIN)
                .andExpect(jsonPath("$.actions").value("activate"))
                .andExpect(jsonPath("$.shipped_actions").value("activate"));

        // Taken away again in Desk: now the app has shipped it here, so it stays away.
        as(put("/api/document/RolePermission/" + rule).contentType(MediaType.APPLICATION_JSON)
                .content("{\"actions\": \"\"}"), ADMIN).andExpect(status().isOk());
        appRoles.run(null);
        String after = as(get("/api/document/RolePermission/" + rule), ADMIN)
                .andReturn().getResponse().getContentAsString();
        Object actions = JsonPath.read(after, "$.actions");
        assertThat(actions == null ? "" : actions.toString()).isBlank();

        // Leave the rule as the app shipped it, for the other tests.
        as(put("/api/document/RolePermission/" + rule).contentType(MediaType.APPLICATION_JSON)
                .content("{\"actions\": \"activate\"}"), ADMIN).andExpect(status().isOk());
    }

    private String roleId(String roleName) throws Exception {
        return JsonPath.read(as(get("/api/document/Role/" + roleName), ADMIN)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String createRole(String roleName) throws Exception {
        return JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + roleName + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void grant(String roleId, String fragment) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + roleId + "\", \"has_access\": true, " + fragment + "}"), ADMIN)
                .andExpect(status().isCreated());
    }

    private String createUser(String name, String roleId) throws Exception {
        String email = name + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("""
                {"email": "%s", "first_name": "%s", "last_name": "Tester", "primary_role": "%s"}
                """.formatted(email, name, roleId)), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mockMvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}

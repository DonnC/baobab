package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabSecurityIntegrationTest {
    @Autowired private BaobabAppRegistry appRegistry;
    @Autowired private BResourceRegistry resources;
    @Autowired private BaobabSecurityBootstrapper bootstrap;

    // The second module is a self-contained permission fixture, not an installed third-party app.
    @BeforeEach
    void preparePermissionFixture() {
        appRegistry.register(new BaobabAppManifest(
                "loan-manager", "loan-manager", "Loan Manager fixture", "com.baobab.test", "loan-manager",
                "0.1.0", "1", List.of(), true, true, "Tests", "Permission isolation fixture"));
        resources.register(new BResourceDefinition(
                "Loan", "Loan", "loan-manager", "tabLoan", true, "UUID", List.of()));
        bootstrap.run(null);
    }

    private static final String TENANT = "tenant-alpha";
    private static final String ACTOR = "developer@baobab.local";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void administratorAndSystemManagerRoleAreProtectedThroughGenericApi() throws Exception {
        String adminPath = "/api/document/User/admin@baobab.local";
        for (String payload : List.of("{\"enabled\":false}", "{\"status\":\"Locked\"}",
                "{\"email\":\"renamed@example.org\"}", "{\"primary_role\":\"" + UUID.randomUUID() + "\"}")) {
            mockMvc.perform(put(adminPath).header("X-Baobab-Tenant", TENANT)
                    .header("X-Baobab-Actor", ACTOR).contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(delete(adminPath).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete("/api/document/Role/System Manager").header("X-Baobab-Tenant", TENANT)
                .header("X-Baobab-Actor", ACTOR)).andExpect(status().isBadRequest());
        mockMvc.perform(get(adminPath).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void exampleUserProfileChangesSurviveBootstrapReplay() throws Exception {
        String path = "/api/document/User/" + ACTOR;
        String response = mockMvc.perform(get(path).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String original = JsonPath.read(response, "$.display_name");
        try {
            mockMvc.perform(put(path).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"display_name\":\"Edited example account\"}"))
                    .andExpect(status().isOk());
            bootstrap.run(null);
            mockMvc.perform(get(path).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.display_name").value("Edited example account"));
        } finally {
            mockMvc.perform(put(path).header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ACTOR)
                    .contentType(MediaType.APPLICATION_JSON).content(JsonMapper.builderWithJackson2Defaults().build()
                            .writeValueAsString(Map.of("display_name", original))))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void shouldSeedDefaultAdminAndDeveloperUsers() throws Exception {
        mockMvc.perform(get("/api/document/User")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("email", "admin@baobab.local"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].email").value("admin@baobab.local"))
                .andExpect(jsonPath("$[0].status").value("Active"));

        mockMvc.perform(get("/api/document/User")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("email", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].email").value(ACTOR))
                .andExpect(jsonPath("$[0].status").value("Active"));
    }

    @Test
    void shouldRestrictModuleAndDocumentAccessWhileExposingRuntimeMetadata() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String roleName = "Task Viewer " + suffix;
        String userEmail = "task-viewer-" + suffix + "@baobab.local";

        String roleResponse = mockMvc.perform(post("/api/document/Role")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role_name": "%s",
                                  "description": "Task-only access"
                                }
                                """.formatted(roleName)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String roleId = JsonPath.read(roleResponse, "$.id");

        createRolePermission(roleId, """
                  "module": "testapp",
                  "has_access": true
                """);

        createRolePermission(roleId, """
                  "document_type": "Task",
                  "has_access": true,
                  "has_read": true
                """);

        mockMvc.perform(post("/api/document/User")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "first_name": "Task",
                                  "last_name": "Viewer",
                                  "primary_role": "%s"
                                }
                                """.formatted(userEmail, roleId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(userEmail));

        mockMvc.perform(get("/api/system/apps")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].appId", contains("testapp")));

        mockMvc.perform(get("/api/system/status")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded_apps", contains("testapp")))
                .andExpect(jsonPath("$.loaded_documents", contains("Comment", "SubTaskItem", "Task", "WorkflowDelegation")))
                .andExpect(jsonPath("$.security.current_user.email").value(userEmail))
                .andExpect(jsonPath("$.security.modules.testapp.access").value(true))
                .andExpect(jsonPath("$.security.modules.testapp.design").value(false))
                .andExpect(jsonPath("$.security.documents.Task.read").value(true));

        mockMvc.perform(get("/api/core/document/Task/form-runtime")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runtime_metadata.currentUser.email").value(userEmail))
                .andExpect(jsonPath("$.runtime_metadata.module").value("testapp"))
                // Permissions come once, with the status above, not with every form.
                .andExpect(jsonPath("$.runtime_metadata.permissions").doesNotExist());

        mockMvc.perform(get("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "subject": "Should be blocked"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BB-20"));

        mockMvc.perform(get("/api/core/document/Project/form-runtime")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BB-20"));
    }

    @Test
    void shouldHideModuleWhenDeveloperRolePermissionIsRemoved() throws Exception {
        String developerRoleResponse = mockMvc.perform(get("/api/document/Role")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("role_name", "Developer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role_name").value("Developer"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String developerRoleId = JsonPath.read(developerRoleResponse, "$[0].id");

        String permissionRowsResponse = mockMvc.perform(get("/api/document/RolePermission")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("role", developerRoleId)
                        .param("module", "loan-manager"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].module").value("loan-manager"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        List<String> permissionNames = JsonPath.read(permissionRowsResponse, "$[*].name");
        for (String permissionName : permissionNames) {
            mockMvc.perform(delete("/api/document/RolePermission/{name}", permissionName)
                            .header("X-Baobab-Tenant", TENANT)
                            .header("X-Baobab-Actor", ACTOR))
                    .andExpect(status().isNoContent());
        }

        mockMvc.perform(get("/api/system/apps")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].appId", contains("testapp")));

        mockMvc.perform(get("/api/system/status")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded_apps", contains("testapp")))
                .andExpect(jsonPath("$.security.modules['loan-manager']").doesNotExist());
    }

    @Test
    void shouldMergePermissionsFromPrimaryAndAdditionalRoles() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String taskRoleId = createRole("Task Role " + suffix, "Task access");
        String loanRoleId = createRole("Loan Role " + suffix, "Loan access");
        String userEmail = "multi-role-" + suffix + "@baobab.local";

        createRolePermission(taskRoleId, """
                  "module": "testapp",
                  "has_access": true
                """);
        createRolePermission(taskRoleId, """
                  "document_type": "Task",
                  "has_access": true,
                  "has_read": true
                """);

        createRolePermission(loanRoleId, """
                  "module": "loan-manager",
                  "has_access": true
                """);
        createRolePermission(loanRoleId, """
                  "document_type": "Loan",
                  "has_access": true,
                  "has_read": true
                """);

        mockMvc.perform(post("/api/document/User")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "first_name": "Multi",
                                  "last_name": "Role",
                                  "primary_role": "%s",
                                  "role_assignments": [
                                    {
                                      "role": "%s"
                                    }
                                  ]
                                }
                                """.formatted(userEmail, taskRoleId, loanRoleId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(userEmail));

        mockMvc.perform(get("/api/system/status")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded_apps", contains("loan-manager", "testapp")))
                .andExpect(jsonPath("$.loaded_documents", contains("Comment", "Loan", "SubTaskItem", "Task", "WorkflowDelegation")))
                .andExpect(jsonPath("$.security.modules.testapp.access").value(true))
                .andExpect(jsonPath("$.security.modules['loan-manager'].access").value(true))
                .andExpect(jsonPath("$.security.documents.Task.read").value(true))
                .andExpect(jsonPath("$.security.documents.Loan.read").value(true));
    }

    @Test
    void shouldKeepDemoMachineClientsValidWhenBootstrapRepeats() throws Exception {
        String token = Base64.getEncoder().encodeToString(
                "developer-client:developer-secret".getBytes(StandardCharsets.UTF_8));
        // Bootstrap must preserve credentials, including across repeated startup.
        for (int attempt = 0; attempt < 3; attempt++) {
            bootstrap.run(null);
            for (String tenant : List.of("default", "tenant-alpha")) {
                mockMvc.perform(get("/api/system/status")
                                .header("X-Baobab-Tenant", tenant)
                                .header("Authorization", "Basic " + token))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.security.current_user.email").value(ACTOR));
            }
        }
    }

    @Test
    void shouldAuthenticateMachineClientAgainstUserCredentials() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String roleId = createRole("Machine Role " + suffix, "API access");
        String userEmail = "machine-" + suffix + "@baobab.local";
        String clientId = "machine-client-" + suffix;
        String clientSecret = "secret-" + suffix;
        String basicToken = Base64.getEncoder()
                .encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));

        createRolePermission(roleId, """
                  "module": "testapp",
                  "has_access": true
                """);
        createRolePermission(roleId, """
                  "document_type": "Task",
                  "has_access": true,
                  "has_read": true
                """);

        mockMvc.perform(post("/api/document/User")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "first_name": "Machine",
                                  "last_name": "Client",
                                  "primary_role": "%s",
                                  "client_auth_enabled": true,
                                  "client_id": "%s",
                                  "client_secret": "%s"
                                }
                                """.formatted(userEmail, roleId, clientId, clientSecret)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(userEmail));

        mockMvc.perform(get("/api/system/status")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("Authorization", "Basic " + basicToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.security.current_user.email").value(userEmail))
                .andExpect(jsonPath("$.loaded_apps", contains("testapp")))
                .andExpect(jsonPath("$.security.modules.testapp.access").value(true))
                .andExpect(jsonPath("$.security.documents.Task.read").value(true));
    }

    private String createRole(String roleName, String description) throws Exception {
        String roleResponse = mockMvc.perform(post("/api/document/Role")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role_name": "%s",
                                  "description": "%s"
                                }
                                """.formatted(roleName, description)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(roleResponse, "$.id");
    }

    private void createRolePermission(String roleId, String payloadFragment) throws Exception {
        mockMvc.perform(post("/api/document/RolePermission")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role": "%s",
                                  "has_access": false,
                                  "has_read": false,
                                  "has_create": false,
                                  "has_write": false,
                                  "has_delete": false,
                                  "can_design": false,
                                  %s
                                }
                                """.formatted(roleId, payloadFragment.strip())))
                .andExpect(status().isCreated());
    }
}

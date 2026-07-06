package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabSecurityIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ACTOR = "developer@baobab.local";

    @Autowired
    private MockMvc mockMvc;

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
                  "module": "task",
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
                .andExpect(jsonPath("$[*].appId", contains("task")));

        mockMvc.perform(get("/api/system/status")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded_apps", contains("task")))
                .andExpect(jsonPath("$.loaded_documents", contains("Task")))
                .andExpect(jsonPath("$.security.current_user.email").value(userEmail))
                .andExpect(jsonPath("$.security.modules.task.access").value(true))
                .andExpect(jsonPath("$.security.modules.task.design").value(false))
                .andExpect(jsonPath("$.security.documents.Task.read").value(true));

        mockMvc.perform(get("/api/core/document/Task/form-runtime")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runtime_metadata.currentUser.email").value(userEmail))
                .andExpect(jsonPath("$.runtime_metadata.permissions.modules.task.access").value(true))
                .andExpect(jsonPath("$.runtime_metadata.permissions.modules.task.design").value(false))
                .andExpect(jsonPath("$.runtime_metadata.permissions.documents.Task.read").value(true))
                .andExpect(jsonPath("$.runtime_metadata.permissions.documents.Task.design").value(false));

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
                .andExpect(jsonPath("$.code").value("ERR-AUTH-002"));

        mockMvc.perform(get("/api/core/document/Project/form-runtime")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", userEmail))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR-AUTH-002"));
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

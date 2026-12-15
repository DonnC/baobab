package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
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

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An app's field policy hides and masks values on the server and keeps masked values from being saved back. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(BaobabFieldPolicyIntegrationTest.TaskPrivacy.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabFieldPolicyIntegrationTest {

    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;

    @TestConfiguration
    static class TaskPrivacy {
        @Bean
        BaobabFieldPolicy taskPrivacy() {
            return new BaobabFieldPolicy() {
                @Override
                public void beforeResponse(String documentType, Map<String, Object> document) {
                    if ("Task".equals(documentType) && !Baobab.can("Task", "DELETE")) {
                        if ("projection-private".equals(document.get("description"))) document.put("subject", "masked");
                        document.remove("completion_artifact_url");
                        document.computeIfPresent("description", (field, value) -> "hidden");
                    }
                }

                @Override
                public Set<String> protectedFields(String documentType) {
                    return "Task".equals(documentType) && !Baobab.can("Task", "DELETE")
                            ? Set.of("description", "completion_artifact_url") : Set.of();
                }
            };
        }
    }

    @Test
    void policyHidesMasksAndProtectsFieldsForUsersItCovers() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String roleId = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Task Clerk " + suffix + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content(
                "{\"role\": \"" + roleId + "\", \"document_type\": \"Task\", \"has_read\": true, \"has_write\": true}"), ADMIN)
                .andExpect(status().isCreated());
        String clerk = "clerk-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + clerk + "\", \"first_name\": \"Clerk\", \"primary_role\": \"" + roleId + "\"}"), ADMIN)
                .andExpect(status().isCreated());

        String task = JsonPath.read(as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "Quarter close", "description": "Acquisition shortlist", "completion_artifact_url": "https://files.example/close"}
                """), ADMIN).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");

        as(get("/api/document/Task/" + task), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("hidden"))
                .andExpect(jsonPath("$.completion_artifact_url").doesNotExist());
        as(get("/api/document/Task"), clerk)
                .andExpect(jsonPath("$[?(@.name == '" + task + "')].description").value("hidden"));

        String privateTask=JsonPath.read(as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"Private projection\",\"description\":\"projection-private\"}"),ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(),"$.name");
        as(get("/api/document/Task").param("fields","name,subject").param("name",privateTask),clerk)
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].subject").value("masked"))
                .andExpect(jsonPath("$[0].description").doesNotExist());

        // The form sends back what it was shown; only the fields the clerk may change are saved.
        as(put("/api/document/Task/" + task).contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "Quarter close review", "description": "hidden", "completion_artifact_url": "https://evil.example"}
                """), clerk).andExpect(status().isOk());

        as(get("/api/document/Task/" + task), ADMIN)
                .andExpect(jsonPath("$.subject").value("Quarter close review"))
                .andExpect(jsonPath("$.description").value("Acquisition shortlist"))
                .andExpect(jsonPath("$.completion_artifact_url").value("https://files.example/close"));

        // Change history shows no values this policy might hide, and cannot be searched for them.
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content(
                "{\"role\": \"" + roleId + "\", \"document_type\": \"Version\", \"has_read\": true}"), ADMIN)
                .andExpect(status().isCreated());
        as(put("/api/document/Task/" + task).contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\": \"Acquisition target named\"}"), ADMIN).andExpect(status().isOk());
        String history = as(get("/api/document/Version?ref_type=Task&limit=1000"), clerk)
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].name").exists()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(history).doesNotContain("Acquisition");
        as(get("/api/document/Version").param("filters", "[[\"changes\",\"like\",\"%Acquisition%\"]]"), clerk)
                .andExpect(status().isBadRequest());
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}

package com.baobab.server.workflow;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.hamcrest.Matcher;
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

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * In production, Desk runs a form script's approved code only. A second System Manager approves each change, and an
 * approved script is changed again through Revise while its approved code keeps running.
 */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.runtime.mode=live")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ClientScriptApprovalIntegrationTest {
    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String SCRIPT = "ClientScript";
    private static final String FORM = "PurchaseRequest";

    @Autowired private MockMvc mvc;

    @Test
    void onlyApprovedCodeRunsAndRevisingKeepsItRunning() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String managers = roleNamed("System Manager");
        String writer = user("writer-" + suffix, managers);
        String reviewer = user("reviewer-" + suffix, managers);

        String name = save(writer, "// first " + suffix);
        runs(not(containsString(suffix)));          // nothing approved yet

        act(name, "Submit", writer).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Review"));
        act(name, "Approve", writer).andExpect(status().isForbidden());      // nobody approves their own change
        act(name, "Approve", reviewer).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Approved"));
        runs(containsString("// first " + suffix));

        // Approved is final, so the script is locked until someone revises it.
        as(put("/api/document/" + SCRIPT + "/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"script\": \"// second " + suffix + "\"}"), writer).andExpect(jsonPath("$.code").value("BB-73"));
        as(get("/api/workflow/" + SCRIPT + "/" + name), writer).andExpect(jsonPath("$.manage", hasItem("Revise")));
        act(name, "Revise", writer).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Draft"));

        // The change, and a request that tries to approve its own code, both wait; the approved code keeps running.
        as(put("/api/document/" + SCRIPT + "/" + name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"script\": \"// second " + suffix + "\", \"approved_script\": \"// sneaked " + suffix + "\"}"), writer)
                .andExpect(status().isOk());
        runs(containsString("// first " + suffix));
        runs(not(containsString("sneaked")));

        act(name, "Submit", writer).andExpect(status().isOk());
        act(name, "Approve", reviewer).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("Approved"));
        runs(containsString("// second " + suffix));
    }

    @Test
    void systemManagersAreToldWhenAScriptChanges() throws Exception {
        as(get("/api/document/NotificationRule/Client script changed"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.recipients").value("role:System Manager"))
                .andExpect(jsonPath("$.document_type").value(SCRIPT));
    }

    private String save(String actor, String code) throws Exception {
        String body = "{\"name\": \"" + FORM + "\", \"document_type\": \"" + FORM + "\", \"enabled\": true, \"script\": \"" + code + "\"}";
        var existing = as(get("/api/document/" + SCRIPT + "/" + FORM), ADMIN).andReturn().getResponse();
        ResultActions saved = existing.getStatus() == 200
                ? as(put("/api/document/" + SCRIPT + "/" + FORM).contentType(MediaType.APPLICATION_JSON).content(body), actor)
                : as(post("/api/document/" + SCRIPT).contentType(MediaType.APPLICATION_JSON).content(body), actor);
        return JsonPath.read(saved.andReturn().getResponse().getContentAsString(), "$.name");
    }

    private void runs(Matcher<String> code) throws Exception {
        as(get("/api/core/document/" + FORM + "/form-runtime"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.client_script.script", code));
    }

    private ResultActions act(String name, String action, String actor) throws Exception {
        return as(post("/api/workflow/" + SCRIPT + "/" + name + "/actions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\": \"" + action + "\"}"), actor);
    }

    private String roleNamed(String name) throws Exception {
        List<String> found = JsonPath.read(as(get("/api/document/Role").param("filters", "[[\"role_name\",\"=\",\"" + name + "\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[*].id");
        return found.getFirst();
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

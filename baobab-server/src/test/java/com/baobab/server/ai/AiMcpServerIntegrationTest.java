package com.baobab.server.ai;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Another AI client at {@code /mcp}: the caller's own permissions, and no changes unless the site allows them. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "spring.ai.mcp.server.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiMcpServerIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private BaobabAiProperties site;

    @org.junit.jupiter.api.BeforeEach
    void turnOn() throws Exception {
        workspaceSwitch(true);
    }

    // Saved as people save it, so the server's own rules for AI Settings apply.
    private void workspaceSwitch(boolean on) throws Exception {
        String body = "{\"enabled\":" + on + "}";
        int found = mvc.perform(as(ADMIN, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                "/api/document/AiSettings/" + AiSettingsService.NAME))).andReturn().getResponse().getStatus();
        if (found == 200) {
            mvc.perform(as(ADMIN, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/AiSettings/" + AiSettingsService.NAME)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))).andExpect(status().isOk());
        } else {
            mvc.perform(as(ADMIN, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/document/AiSettings")
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))).andExpect(status().isCreated());
        }
    }

    @Test
    void theWorkspaceSwitchCoversMcp() throws Exception {
        workspaceSwitch(false);
        try {
            mvc.perform(as(ADMIN, call("count_records", "{\"document_type\":\"Role\"}"))).andExpect(jsonPath("$.result.isError").value(true))
                    .andExpect(jsonPath("$.result.content[0].text").value(containsString("not turned on for this workspace")));
        } finally {
            workspaceSwitch(true);
        }
    }

    @Test
    void itListsTheAssistantsToolsWithoutTheFormOnes() throws Exception {
        mvc.perform(as(ADMIN, request("tools/list", "{}"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[*].name").value(hasItems("search_records", "count_records", "update_record")))
                .andExpect(jsonPath("$.result.tools[*].name").value(not(hasItem("propose_field_values"))));
    }

    @Test
    void readsRunAsTheCaller() throws Exception {
        mvc.perform(as(ADMIN, call("count_records", "{\"document_type\":\"Role\"}"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("\"count\":")));
        mvc.perform(as("someone.else@example.test", call("count_records", "{\"document_type\":\"Role\"}")))
                .andExpect(jsonPath("$.result.isError").value(true));
    }

    @Test
    void changesAreRefusedUntilTheSiteAllowsThem() throws Exception {
        String task = "{\"document_type\":\"Task\",\"values\":{\"subject\":\"From another client\"}}";
        mvc.perform(as(ADMIN, call("create_record", task))).andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("The assistant may not change data")));
        site.getMcp().setAllowChanges(true);
        try {
            mvc.perform(as(ADMIN, call("create_record", task))).andExpect(jsonPath("$.result.isError").value(false));
            // Baobab's own documents stay out of reach, whatever the site allows.
            mvc.perform(as(ADMIN, call("delete_record", "{\"document_type\":\"AuditEvent\",\"name\":\"x\"}")))
                    .andExpect(jsonPath("$.result.isError").value(true));
        } finally {
            site.getMcp().setAllowChanges(false);
        }
    }

    private static MockHttpServletRequestBuilder call(String tool, String input) {
        return request("tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + input + "}");
    }

    private static MockHttpServletRequestBuilder request(String method, String params) {
        return post("/mcp").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}");
    }

    private static MockHttpServletRequestBuilder as(String actor, MockHttpServletRequestBuilder request) {
        return request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor);
    }
}

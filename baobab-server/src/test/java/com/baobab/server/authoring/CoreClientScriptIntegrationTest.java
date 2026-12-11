package com.baobab.server.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.server.BaobabServerApplication;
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

/** Core documents' client scripts ship with the framework and, like core documents, change only in contributor mode. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.runtime.allow-core-document-authoring=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoreClientScriptIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private MockMvc mvc;

    @Test
    void coreScriptsShipAndCannotBeChangedOutsideContributorMode() throws Exception {
        String shipped = as(get("/api/core/document/NotificationChannel/client-script")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(shipped).contains("settings_example").contains("Send test");
        as(get("/api/core/document/NotificationRule/client-script")).andExpect(status().isOk());
        as(get("/api/core/document/NotificationTemplate/client-script")).andExpect(status().isOk());
        as(get("/api/core/document/AiSettings/client-script")).andExpect(status().isOk())
                .andExpect(jsonPath("$.script").value(org.hamcrest.Matchers.containsString("/api/ai/check")));

        String script = "{\"script\": \"frm.on('refresh', () => {});\", \"enabled\": true}";
        as(put("/api/core/document/NotificationChannel/client-script").contentType(MediaType.APPLICATION_JSON).content(script))
                .andExpect(status().isForbidden());
        // Generic REST is no way around it.
        as(put("/api/document/ClientScript/NotificationChannel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"script\": \"// changed\"}")).andExpect(status().isForbidden());
        as(post("/api/document/ClientScript").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"x\", \"document_type\": \"NotificationRule\", \"script\": \"// new\"}"))
                .andExpect(status().isForbidden());
        as(delete("/api/document/ClientScript/NotificationChannel")).andExpect(status().isForbidden());
        as(get("/api/core/document/NotificationChannel/client-script")).andExpect(status().isOk())
                .andExpect(jsonPath("$.script").value(org.hamcrest.Matchers.containsString("settings_example")));
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN));
    }
}

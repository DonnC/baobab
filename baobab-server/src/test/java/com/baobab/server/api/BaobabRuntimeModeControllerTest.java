package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        classes = BaobabServerApplication.class,
        properties = "baobab.runtime.mode=live")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabRuntimeModeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldExposeLiveModeCapabilities() throws Exception {
        mockMvc.perform(get("/api/system/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("live"))
                .andExpect(jsonPath("$.capabilities.authoring_mutation").value(false));
    }

    @Test
    void shouldBlockAuthoringMutationsInLiveMode() throws Exception {
        mockMvc.perform(put("/api/core/document/Task/client-script")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", "alice")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "script": "frm.on('refresh', () => {});",
                                  "enabled": true,
                                  "version": "1"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR-AUTH-002"));
    }
}

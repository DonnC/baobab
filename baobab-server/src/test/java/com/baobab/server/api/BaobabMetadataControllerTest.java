package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
class BaobabMetadataControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldServeTaskSchemaFromClasspathMetadata() throws Exception {
        mockMvc.perform(get("/api/core/document/Task/schema"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource_name").value("Task"))
                .andExpect(jsonPath("$.table_name").value("tabTask"))
                .andExpect(jsonPath("$.tenant_scoped").value(true));
    }

    @Test
    void shouldKeepLegacyDoctypeSchemaAliasWorkingDuringRename() throws Exception {
        mockMvc.perform(get("/api/core/doctype/Task/schema"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource_name").value("Task"));
    }

    @Test
    void shouldExposeLoadedAppsFromClasspathManifests() throws Exception {
        mockMvc.perform(get("/api/system/apps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].appId").value("task"))
                .andExpect(jsonPath("$[0].enabled").value(true));
    }
}

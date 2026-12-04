package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabWebPageControllerTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ACTOR = "developer@baobab.local";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldResolveSeededTaskOperationsWebPage() throws Exception {
        mockMvc.perform(get("/api/web-pages/resolve")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("path", "/task/operations-overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Task summary"))
                .andExpect(jsonPath("$.module").value("task"))
                .andExpect(jsonPath("$.route_path").value("/task/operations-overview"))
                .andExpect(jsonPath("$.script").isString())
                .andExpect(jsonPath("$.template").isString());
    }

    @Test
    void listsAnAppsPagesForItsModulePage() throws Exception {
        mockMvc.perform(get("/api/system/apps/task/pages")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.web_pages[0].title").value("Task summary"))
                .andExpect(jsonPath("$.web_pages[0].route_path").value("/task/operations-overview"))
                .andExpect(jsonPath("$.portals").isArray());
    }
}

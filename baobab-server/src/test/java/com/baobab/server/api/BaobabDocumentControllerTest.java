package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabDocumentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS tabSubTaskItem");
        jdbcTemplate.execute("DROP TABLE IF EXISTS tabTask");
        jdbcTemplate.execute("""
                CREATE TABLE tabTask (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    docstatus INTEGER NOT NULL,
                    subject VARCHAR(255) NOT NULL,
                    status VARCHAR(64) NOT NULL,
                    priority VARCHAR(64) NOT NULL,
                    due_date DATE NULL,
                    project VARCHAR(140) NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);
        jdbcTemplate.execute("CREATE UNIQUE INDEX idx_task_tenant_name ON tabTask (tenant_id, name)");
        jdbcTemplate.execute("""
                CREATE TABLE tabSubTaskItem (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    docstatus INTEGER NOT NULL,
                    parent VARCHAR(140) NOT NULL,
                    parenttype VARCHAR(140) NOT NULL,
                    parentfield VARCHAR(140) NOT NULL,
                    idx INTEGER NULL,
                    title VARCHAR(255) NOT NULL,
                    status VARCHAR(64) NOT NULL,
                    due_date DATE NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);
    }

    @Test
    void shouldCreateAndRetrieveTaskThroughGenericDocumentApi() throws Exception {
        String responseBody = mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", "alice")
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Prepare collections report",
                                  "status": "Open",
                                  "priority": "High",
                                  "description": "Use yesterday's branch figures",
                                  "assigned_to": "manager@example.com"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", matchesPattern("TSK-\\d{4}-\\d{5}")))
                .andExpect(jsonPath("$.subject").value("Prepare collections report"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String name = com.jayway.jsonpath.JsonPath.read(responseBody, "$.name");

        mockMvc.perform(get("/api/document/Task/{name}", name)
                        .header("X-Baobab-Tenant", "tenant-alpha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.description").value("Use yesterday's branch figures"))
                .andExpect(jsonPath("$.assigned_to").value("manager@example.com"));
    }

    @Test
    void shouldListOnlyTenantOwnedDocumentsThroughGenericDocumentApi() throws Exception {
        createTask("tenant-alpha", "Alpha 1");
        createTask("tenant-beta", "Beta 1");

        mockMvc.perform(get("/api/document/Task")
                        .header("X-Baobab-Tenant", "tenant-alpha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].subject").value("Alpha 1"));
    }

    @Test
    void shouldKeepLegacyResourceAliasWorkingDuringRename() throws Exception {
        mockMvc.perform(post("/api/resource/Task")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", "alice")
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "Compatibility smoke test"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("Open"))
                .andExpect(jsonPath("$.priority").value("Medium"));
    }

    private void createTask(String tenantId, String subject) throws Exception {
        mockMvc.perform(post("/api/document/Task")
                        .header("X-Baobab-Tenant", tenantId)
                        .header("X-Baobab-Actor", "seed")
                        .contentType("application/json")
                        .content("""
                                {
                                  "subject": "%s",
                                  "status": "Open",
                                  "priority": "Medium"
                                }
                                """.formatted(subject)))
                .andExpect(status().isCreated());
    }
}

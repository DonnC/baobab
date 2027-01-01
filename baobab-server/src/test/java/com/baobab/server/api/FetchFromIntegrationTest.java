package com.baobab.server.api;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import com.jayway.jsonpath.JsonPath;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.baobab.core.security.BaobabSecurityService.ADMIN_EMAIL;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FetchFromIntegrationTest.Rules.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FetchFromIntegrationTest {

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;

    private String first;
    private String second;
    private String firstProject;

    @TestConfiguration
    static class Rules {
        @Bean
        BaobabRecordScope fetchScope() {
            return type -> "Task".equals(type) && user().startsWith("fetch-clerk")
                    ? List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "Mine%")) : List.of();
        }

        @Bean
        BaobabFieldPolicy fetchPolicy() {
            return new BaobabFieldPolicy() {
                @Override public void beforeResponse(String type, Map<String, Object> document) {
                    if ("Task".equals(type) && user().startsWith("fetch-clerk")) document.remove("status");
                }
            };
        }

        private static String user() {
            return TenantContext.current().map(TenantExecution::userId).orElse("");
        }
    }

    @BeforeEach
    void records() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
        design("task.subject").andExpect(status().isOk());
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        firstProject = create("Project", "{\"project_name\": \"Fetch " + suffix + "\", \"status\": \"Planning\"}");
        first = create("Task", "{\"subject\": \"Mine " + suffix + "\", \"status\": \"Blocked\", \"project\": \"" + firstProject + "\"}");
        second = create("Task", "{\"subject\": \"Other " + suffix + "\", \"status\": \"Done\", \"project\": \"" + firstProject + "\"}");
    }

    @Test
    void copiesFromTheLinkedRecordWhenTheLinkChanges() throws Exception {
        String name = JsonPath.read(note(ADMIN_EMAIL, "{\"task\": \"" + first + "\"}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.subject", containsString("Mine"))).andExpect(jsonPath("$.state").value("Blocked"))
                .andExpect(jsonPath("$.project").value(firstProject)).andReturn().getResponse().getContentAsString(), "$.name");

        change(name, "{\"task\": \"" + second + "\"}").andExpect(jsonPath("$.state").value("Done"));
        // The same record again leaves what was typed; another record with a value given keeps that value.
        change(name, "{\"task\": \"" + second + "\", \"state\": \"Own\"}").andExpect(jsonPath("$.state").value("Own"));
        change(name, "{\"task\": \"" + first + "\", \"state\": \"Given\"}").andExpect(jsonPath("$.state").value("Given"))
                .andExpect(jsonPath("$.subject", containsString("Mine")));
        change(name, "{\"task\": null}").andExpect(jsonPath("$.subject").doesNotExist());
    }

    @Test
    void aFieldSentEmptyStaysEmpty() throws Exception {
        String name = JsonPath.read(note(ADMIN_EMAIL, "{\"task\": \"" + first + "\", \"subject\": \"\", \"project\": null}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("Blocked"))
                .andExpect(jsonPath("$.subject", Matchers.blankOrNullString()))
                .andExpect(jsonPath("$.project").doesNotExist()).andReturn().getResponse().getContentAsString(), "$.name");
        change(name, "{\"task\": \"" + second + "\", \"state\": null}").andExpect(jsonPath("$.state").doesNotExist())
                .andExpect(jsonPath("$.subject", containsString("Other")));
    }

    @Test
    void givesNothingTheUserMayNotRead() throws Exception {
        String role = create("Role", "{\"role_name\": \"Fetch " + UUID.randomUUID() + "\"}");
        create("RolePermission", "{\"role\": \"" + role + "\", \"document_type\": \"FetchNote\", \"has_read\": true, \"has_create\": true}");
        String outsider = user("fetch-outsider", role);
        note(outsider, "{\"task\": \"" + first + "\"}").andExpect(status().isCreated()).andExpect(jsonPath("$.subject").doesNotExist());

        create("RolePermission", "{\"role\": \"" + role + "\", \"document_type\": \"Task\", \"has_read\": true}");
        String clerk = user("fetch-clerk", role);
        note(clerk, "{\"task\": \"" + first + "\"}").andExpect(jsonPath("$.subject", containsString("Mine")))
                .andExpect(jsonPath("$.state").doesNotExist()); // hidden from them by a field policy
        note(clerk, "{\"task\": \"" + second + "\"}").andExpect(jsonPath("$.subject").doesNotExist()); // outside their scope
    }

    @Test
    void refusesADesignThatCannotWork() throws Exception {
        design("task.nothing").andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("cannot use nothing of Task")));
        design("missing.subject").andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("needs a Link field named missing")));
        design("task.").andExpect(status().isBadRequest());
        design("task.sub_task_items").andExpect(status().isBadRequest());
    }

    @Test
    void refusesToNameRecordsFromAFieldTheDocumentLacks() throws Exception {
        design("task.subject", "field:missing").andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("'missing'")));
        design("task.subject", "FN-{branch}-{###}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail", containsString("'branch'")));
        design("task.subject", "FN-{YYYY}").andExpect(status().isBadRequest());
        design("task.subject", "FN-{subject}-{###}").andExpect(status().isOk());
        design("task.subject", "UUID").andExpect(status().isOk());
    }

    private ResultActions design(String subjectFrom) throws Exception {
        return design(subjectFrom, "UUID");
    }

    private ResultActions design(String subjectFrom, String names) throws Exception {
        return as(put("/api/core/document/FetchNote/authoring").contentType(MediaType.APPLICATION_JSON).content("""
                { "vant_schema": { "name": "FetchNote", "module": "testapp", "description": "Fetch Note",
                  "metadata": { "resource_label": "Fetch Note", "table_name": "tabFetchNote", "tenant_scoped": true, "autoname": "%s" },
                  "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "c", "fields": [
                    { "id": "task", "fieldname": "task", "label": "Task", "fieldtype": "Link", "options": "Task" },
                    { "id": "subject", "fieldname": "subject", "label": "Subject", "fieldtype": "Data", "fetch_from": "%s" },
                    { "id": "state", "fieldname": "state", "label": "State", "fieldtype": "Data", "fetch_from": "task.status" },
                    { "id": "project", "fieldname": "project", "label": "Project", "fieldtype": "Link", "options": "Project", "fetch_from": "task.project" }
                  ] }] }] } }
                """.formatted(names, subjectFrom)), ADMIN_EMAIL);
    }

    private ResultActions note(String actor, String body) throws Exception {
        return as(post("/api/document/FetchNote").contentType(MediaType.APPLICATION_JSON).content(body), actor);
    }

    private ResultActions change(String name, String body) throws Exception {
        return as(put("/api/document/FetchNote/{name}", name).contentType(MediaType.APPLICATION_JSON).content(body), ADMIN_EMAIL)
                .andExpect(status().isOk());
    }

    private String user(String label, String role) throws Exception {
        String email = label + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.org";
        create("User", "{\"email\": \"" + email + "\", \"first_name\": \"" + label + "\", \"primary_role\": \"" + role + "\"}");
        return email;
    }

    private String create(String type, String body) throws Exception {
        return JsonPath.read(as(post("/api/document/" + type).contentType(MediaType.APPLICATION_JSON).content(body), ADMIN_EMAIL)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}

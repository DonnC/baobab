package com.baobab.server.api;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/** An HR app, installed from source, adds its own fields to the core User document without changing it. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabCustomizationIntegrationTest {

    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String TENANT = "default";
    private static final Path WORKSPACE = createWorkspace();
    private static final Path USER_CUSTOMIZATIONS = WORKSPACE.resolve("baobab-apps/baobab-hr/src/main/resources/baobab/customizations/User");

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("baobab.bootstrap.workspace-root", WORKSPACE::toString);
        registry.add("baobab.bootstrap.apps-directory", () -> "baobab-apps");
    }

    @Test
    void customFieldsBecomeColumnsAndKeepTheirValuesOnTheTypedUser() throws Exception {
        assertThat(columnExists("custom_hr_branch")).isTrue();
        as(get("/api/core/document/User/form-runtime"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customizations[0].owner").value("hr"))
                .andExpect(jsonPath("$.customizations[0].label").value("HR"))
                .andExpect(jsonPath("$.customizations[0].fields[0].field.fieldname").value("custom_hr_branch"))
                .andExpect(jsonPath("$.customizations[0].fields[0].placement.after").value("email"))
                // The original form is unchanged; Desk composes the customizations onto it.
                .andExpect(jsonPath("$.vant_schema..fields[?(@.fieldname == 'custom_hr_branch')]").isEmpty());

        String email = "clerk-" + UUID.randomUUID().toString().substring(0, 8) + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\", \"first_name\": \"Clerk\", \"custom_hr_branch\": \"North\"}"))
                .andExpect(status().isCreated());

        as(get("/api/document/User/" + email))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.custom_hr_branch").value("North"));
    }

    @Test
    void aDeveloperAddsAndRemovesFieldsThroughTheCustomizeScreen() throws Exception {
        as(get("/api/core/document/User/customizations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apps[?(@.app_id == 'hr')].editable").value(true));

        String saved = as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON).content("""
                {
                  "owner": "hr",
                  "sections": [{ "section": { "id": "custom_hr_section_organisation", "label": "Organisation",
                                              "columns": [{ "id": "id_7_abcde", "fields": [] }] },
                                 "placement": { "after": "account" } }],
                  "fields": [
                    { "field": { "id": "id_1_x", "fieldname": "custom_hr_branch", "fieldtype": "Data", "label": "Branch",
                                 "hidden": false, "description": "", "mandatory": true },
                      "placement": { "after": "email" } },
                    { "field": { "id": "id_2_y", "fieldname": "custom_hr_cost_centre", "fieldtype": "Data", "label": "Cost centre",
                                 "custom": { "owner": "hr" } },
                      "placement": { "column": "custom_hr_section_organisation_column_1", "ignored": "x" } }
                  ]
                }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[1].field.id").value("custom_hr_cost_centre"))
                .andExpect(jsonPath("$.fields[1].field.custom").doesNotExist())
                .andExpect(jsonPath("$.fields[1].placement.ignored").doesNotExist())
                .andExpect(jsonPath("$.sections[0].section.columns[0].id").value("custom_hr_section_organisation_column_1"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<List<String>>read(saved, "$.fields[*].field.fieldname")).containsExactly("custom_hr_branch", "custom_hr_cost_centre");
        assertThat(USER_CUSTOMIZATIONS.resolve("custom_hr_cost_centre.json")).exists();
        // Settings left at their default are not written; chosen ones are.
        assertThat(Files.readString(USER_CUSTOMIZATIONS.resolve("custom_hr_branch.json")))
                .contains("\"mandatory\" : true").doesNotContain("hidden").doesNotContain("description");
        assertThat(USER_CUSTOMIZATIONS.resolve("custom_hr_section_organisation.section.json")).exists();
        assertThat(columnExists("custom_hr_cost_centre")).isTrue();
        as(get("/api/core/document/User/schema"))
                .andExpect(jsonPath("$.fields[?(@.fieldname == 'custom_hr_cost_centre')]").isNotEmpty());

        as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON).content("""
                { "owner": "hr", "fields": [
                    { "field": { "fieldname": "custom_hr_branch", "fieldtype": "Data", "label": "Branch" }, "placement": { "after": "email" } } ] }
                """))
                .andExpect(status().isOk());
        assertThat(USER_CUSTOMIZATIONS.resolve("custom_hr_cost_centre.json")).doesNotExist();
        assertThat(USER_CUSTOMIZATIONS.resolve("custom_hr_section_organisation.section.json")).doesNotExist();
        // The column is retired, not dropped: its data is kept under a __del_ name.
        assertThat(columnExists("custom_hr_cost_centre")).isFalse();
        as(get("/api/core/document/User/schema"))
                .andExpect(jsonPath("$.fields[?(@.fieldname == 'custom_hr_cost_centre')]").isEmpty());
    }

    @Test
    void customizationsKeepToTheirRules() throws Exception {
        String wrongPrefix = """
                { "owner": "hr", "fields": [ { "field": { "fieldname": "branch", "fieldtype": "Data", "label": "Branch" }, "placement": {} } ] }
                """;
        as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON).content(wrongPrefix))
                .andExpect(status().isBadRequest());

        String taken = """
                { "owner": "hr", "fields": [ { "field": { "fieldname": "custom_hr_branch", "fieldtype": "Data", "label": "A" }, "placement": {} },
                                             { "field": { "fieldname": "custom_hr_branch", "fieldtype": "Data", "label": "B" }, "placement": {} } ] }
                """;
        as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON).content(taken))
                .andExpect(status().isBadRequest());

        // A table whose rows have a table (here the type itself) is refused, and nothing is written.
        String nested = """
                { "owner": "hr", "fields": [ { "field": { "fieldname": "custom_hr_team", "fieldtype": "Table", "label": "Team", "options": "User" }, "placement": {} } ] }
                """;
        as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON).content(nested))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(Matchers.containsString("A table inside table rows is not supported yet")));
        assertThat(USER_CUSTOMIZATIONS.resolve("custom_hr_team.json")).doesNotExist();
        // Other spellings of a table are caught too, and a row type must be named exactly.
        as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON).content(nested.replace("\"Table\"", "\"JSON Table\"")))
                .andExpect(status().isBadRequest());
        as(put("/api/core/document/User/customizations/hr").contentType(MediaType.APPLICATION_JSON)
                        .content(nested.replace("\"options\": \"User\"", "\"options\": \"user\"")))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(Matchers.containsString("is not a document type here")));

        String fine = """
                { "owner": "hr", "fields": [ { "field": { "fieldname": "custom_hr_note", "fieldtype": "Data", "label": "Note" }, "placement": {} } ] }
                """;
        // Evidence records are written by Baobab, and an app not installed from source here cannot be changed.
        as(put("/api/core/document/AuditEvent/customizations/hr").contentType(MediaType.APPLICATION_JSON).content(fine))
                .andExpect(status().isForbidden());
        as(put("/api/core/document/User/customizations/payroll").contentType(MediaType.APPLICATION_JSON)
                .content(fine.replace("custom_hr_note", "custom_payroll_note").replace("\"hr\"", "\"payroll\"")))
                .andExpect(status().isForbidden());
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN));
    }

    private boolean columnExists(String column) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(COLUMN_NAME) = ?", Integer.class, column);
        return count != null && count > 0;
    }

    private static Path createWorkspace() {
        try {
            Path root = Files.createTempDirectory("baobab-customization");
            Path app = root.resolve("baobab-apps/baobab-hr/src/main/resources");
            Files.createDirectories(app.resolve("baobab/customizations/User"));
            Files.createDirectories(root.resolve(".baobab"));
            Files.writeString(app.resolve("baobab-app.json"), """
                    { "app_id": "hr", "app_name": "baobab-hr", "app_label": "HR", "package_name": "org.example.hr",
                      "artifact_id": "baobab-hr", "version": "0.1.0", "manifest_version": "1",
                      "dependencies": ["baobab-core"], "installed": true, "enabled": true,
                      "author": "Example", "description": "People and branches" }
                    """);
            Files.writeString(app.resolve("baobab/customizations/User/custom_hr_branch.json"), """
                    { "document_type": "User", "placement": { "after": "email" },
                      "field": { "id": "custom_hr_branch", "fieldname": "custom_hr_branch", "fieldtype": "Data", "label": "Branch" } }
                    """);
            Files.writeString(root.resolve(".baobab/installed-apps.json"), """
                    { "version": 1, "apps": [ { "app_id": "hr", "artifact_id": "baobab-hr", "installed": true, "enabled": true, "install_order": 10 } ] }
                    """);
            return root;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

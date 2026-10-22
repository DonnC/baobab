package com.baobab.server.api;

import com.baobab.server.BaobabServerApplication;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.server.authoring.WorkspaceBaobabDocumentBlueprintWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BaobabMetadataControllerTest {

    @MockBean
    private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;

    @SpyBean
    private BaobabGeneratorService generatorService;

    @BeforeEach
    void isolateGeneratedSourceFiles() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
    }

    private static final String TENANT = "tenant-alpha";
    private static final String ACTOR = "developer@baobab.local";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldServeTaskSchemaFromInstalledWorkspaceMetadata() throws Exception {
        mockMvc.perform(get("/api/core/document/Task/schema")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource_name").value("Task"))
                .andExpect(jsonPath("$.table_name").value("tabTask"))
                .andExpect(jsonPath("$.tenant_scoped").value(true));
    }

    @Test
    void shouldBootstrapBundledTaskAuthoringWithValidVantSchema() throws Exception {
        mockMvc.perform(get("/api/core/document/Task/authoring")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document_type").value("Task"))
                .andExpect(jsonPath("$.vant_schema.name").value("Task"))
                .andExpect(jsonPath("$.vant_schema.module").value("task"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns_count").value(2))
                .andExpect(jsonPath("$.vant_schema.actions.save.label").value("Save Draft"))
                .andExpect(jsonPath("$.vant_schema.actions.submit.label").value("Save"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[3].fieldtype").value("Link"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[3].link_config.data_source")
                        .value("/api/core/document/Project/options"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[3].link_config.mapping.id")
                        .value("id"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[1].fields[0].fieldtype").value("Text"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[4].fieldtype").value("ChildTable"));
    }

    @Test
    void shouldKeepLegacyDoctypeSchemaAliasWorkingDuringRename() throws Exception {
        mockMvc.perform(get("/api/core/doctype/Task/schema")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource_name").value("Task"));
    }

    @Test
    void shouldExposeLoadedAppsFromInstalledWorkspaceManifests() throws Exception {
        mockMvc.perform(get("/api/system/apps")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[*].appId", containsInAnyOrder("task")));
    }

    @Test
    void shouldExposeModuleAndDocumentOptionSourcesForDeskLinkFields() throws Exception {
        mockMvc.perform(get("/api/core/document/Module/options")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("q", "task"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("task"))
                .andExpect(jsonPath("$.items[0].title").value("Task"));

        mockMvc.perform(get("/api/core/document/Document/options")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("q", "RolePermission"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("RolePermission"));
    }

    @Test
    void shouldExposeRolePermissionAuthoringAsUrlLookupFields() throws Exception {
        mockMvc.perform(get("/api/core/document/RolePermission/authoring")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[1].fieldtype").value("Url"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[1].link_config.data_source")
                        .value("/api/core/document/Module/options"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[1].fields[0].fieldtype").value("Url"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[1].fields[0].link_config.data_source")
                        .value("/api/core/document/Document/options"));
    }

    @Test
    void shouldExposeUserAndWebPageFrameworkMetadata() throws Exception {
        mockMvc.perform(get("/api/core/document/User/schema")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[?(@.fieldname=='role_assignments')].options").value("UserRoleAssignment"))
                .andExpect(jsonPath("$.fields[?(@.fieldname=='client_auth_enabled')].fieldtype").value("boolean"))
                .andExpect(jsonPath("$.fields[?(@.fieldname=='client_id')].fieldtype").value("data"));

        mockMvc.perform(get("/api/core/document/WebPage/schema")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource_name").value("WebPage"))
                .andExpect(jsonPath("$.fields[?(@.fieldname=='route_path')].fieldtype").value("data"))
                .andExpect(jsonPath("$.fields[?(@.fieldname=='module')].options").value("Module"));
    }

    @Test
    void shouldPaginateAppsList() throws Exception {
        mockMvc.perform(get("/api/system/apps")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .param("limit", "1")
                        .param("offset", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void shouldExposeBuilderRuntimeModeAndRequestId() throws Exception {
        mockMvc.perform(get("/api/system/status")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR)
                        .header("X-Baobab-Request-Id", "req-test-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("builder"))
                .andExpect(jsonPath("$.capabilities.authoring_mutation").value(true))
                .andExpect(jsonPath("$.security.current_user.email").value(ACTOR))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("X-Baobab-Request-Id", "req-test-001"));
    }

    @Test
    void shouldSaveDocTypeAuthoringPayloadAndExposeDerivedSchema() throws Exception {
        mockMvc.perform(put("/api/core/doctype/Inspection/authoring")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "vant_schema": {
                                    "name": "Inspection",
                                    "module": "quality",
                                    "metadata": {
                                      "tenant_scoped": true,
                                      "autoname": "INSP-{#####}",
                                      "track_changes": true
                                    },
                                    "sections": [
                                      {
                                        "id": "section_main",
                                        "columns": [
                                          {
                                            "id": "main_left",
                                            "fields": [
                                              {
                                                "id": "url",
                                                "fieldname": "url",
                                                "label": "Url",
                                                "fieldtype": "Url",
                                                "in_list_view": true
                                              },
                                              {
                                                "id": "items",
                                                "fieldname": "items",
                                                "label": "Items",
                                                "fieldtype": "ChildTable",
                                                "in_list_view": true,
                                                "options": "Inspection Item"
                                              }
                                            ]
                                          }
                                        ]
                                      }
                                    ]
                                  },
                                  "extracted_schema": {
                                    "is_child_doctype": false,
                                    "fields": [
                                      {
                                        "fieldname": "url",
                                        "fieldtype": "Url",
                                        "mandatory": false,
                                        "index": false,
                                        "in_list_view": true,
                                        "virtual": false
                                      },
                                      {
                                        "fieldname": "items",
                                        "fieldtype": "ChildTable",
                                        "mandatory": false,
                                        "index": false,
                                        "in_list_view": true,
                                        "virtual": false,
                                        "options": "Inspection Item"
                                      }
                                    ]
                                  },
                                  "client_script": {
                                    "script": "frappe.ui.form.on('Inspection', {});",
                                    "enabled": true,
                                    "version": "1"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document_type").value("Inspection"))
                .andExpect(jsonPath("$.client_script.script").value("frappe.ui.form.on('Inspection', {});"));

        mockMvc.perform(get("/api/core/document/Inspection/schema")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource_name").value("Inspection"))
                .andExpect(jsonPath("$.fields[0].fieldtype").value("data"))
                .andExpect(jsonPath("$.fields[1].fieldtype").value("table"));

        mockMvc.perform(get("/api/core/doctype/Inspection/authoring")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vant_schema.name").value("Inspection"));

        mockMvc.perform(get("/api/core/doctype/Inspection/client-script")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.script").value("frappe.ui.form.on('Inspection', {});"));
    }

    @Test
    void shouldPersistDocumentClientScriptAndExposeRuntimeBundle() throws Exception {
        mockMvc.perform(put("/api/core/document/Task/client-script")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "script": "frm.on('refresh', (value, frm) => frm.set_intro('Ready', 'blue'));",
                                  "enabled": true,
                                  "version": "3",
                                  "metadata": {
                                    "preview_mode": true
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.version").value("3"));

        mockMvc.perform(get("/api/core/document/Task/client-script")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.script").value("frm.on('refresh', (value, frm) => frm.set_intro('Ready', 'blue'));"))
                .andExpect(jsonPath("$.metadata.preview_mode").value(true));

        mockMvc.perform(get("/api/core/document/Task/form-runtime")
                        .header("X-Baobab-Tenant", TENANT)
                        .header("X-Baobab-Actor", ACTOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document_type").value("Task"))
                .andExpect(jsonPath("$.vant_schema.name").value("Task"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[0].fieldname").exists())
                .andExpect(jsonPath("$.vant_schema.actions.save.label").value("Save Draft"))
                .andExpect(jsonPath("$.vant_schema.sections[0].columns[0].fields[3].link_config.data_source")
                        .value("/api/core/document/Project/options"))
                .andExpect(jsonPath("$.document_schema.resource_name").value("Task"))
                .andExpect(jsonPath("$.client_script.enabled").value(true))
                .andExpect(jsonPath("$.script_editor.provider").value("vant-monaco"))
                .andExpect(jsonPath("$.script_editor.runtime_api").value("frm"))
                .andExpect(jsonPath("$.runtime_metadata.currentUser.email").value(ACTOR))
                .andExpect(jsonPath("$.runtime_metadata.permissions.modules.task.access").value(true))
                .andExpect(jsonPath("$.runtime_metadata.permissions.documents.Task.read").value(true));

        mockMvc.perform(put("/api/core/document/Task/client-script")
                        .header("X-Baobab-Tenant", "tenant-alpha")
                        .header("X-Baobab-Actor", ACTOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "script": "frm.on('refresh', (value, frm) => frm.set_intro('Changed', 'green'));",
                                  "enabled": true,
                                  "version": "4",
                                  "metadata": {
                                    "preview_mode": true
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("4"));

        mockMvc.perform(get("/api/document/Version")
                .header("X-Baobab-Tenant", TENANT)
                .header("X-Baobab-Actor", ACTOR)
                .param("ref_doctype", "ClientScript"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ref_doctype").value("ClientScript"))
                .andExpect(jsonPath("$[0].changes")
                        .value(containsString("frm.on('refresh', (value, frm) => frm.set_intro('Changed', 'green'));")));
    }
}

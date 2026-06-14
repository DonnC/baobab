package com.baobab.server.authoring;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.schema.BaobabExtractedFieldContract;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.baobab.server.config.BaobabBootstrapProperties;
import com.baobab.server.config.BaobabWorkspaceLocator;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BaobabDocTypeAuthoringServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldSaveAuthoringPayloadAndRefreshRuntimeSchema() throws Exception {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        ObjectMapper objectMapper = new ObjectMapper();
        BaobabDocTypeAuthoringService service = new BaobabDocTypeAuthoringService(
                new InMemoryBaobabDocTypeAuthoringStore(),
                registry,
                new BaobabExtractedSchemaMapper(),
                new BaobabAuthoringContractFactory(objectMapper),
                mock(BaobabGeneratorService.class),
                mock(WorkspaceBaobabDocumentBlueprintWriter.class),
                emptyAppResourceLoader(objectMapper),
                workspaceLocator(),
                ".baobab/test-runtime-schema");

        BaobabDocTypeAuthoringRecord saved = service.save(
                "Inspection",
                new BaobabDocTypeAuthoringRequest(
                        objectMapper.valueToTree(Map.of("name", "Inspection", "sections", List.of())),
                        new BaobabExtractedSchemaContract(
                                "Inspection",
                                "Inspection",
                                "quality",
                                "tabInspection",
                                true,
                                "INSP-{#####}",
                                true,
                                false,
                                List.of(
                                        new BaobabExtractedFieldContract("url", "url", "Url", "Url", false,
                                                null, false, false, false, false, null),
                                        new BaobabExtractedFieldContract("customer", "customer", "Customer", "Link", false,
                                                null, true, true, false, false, "Customer"))),
                        new BaobabClientScriptDefinition("frappe.ui.form.on('Inspection', {});", true, "1", null)));

        assertThat(saved.documentType()).isEqualTo("Inspection");
        assertThat(saved.clientScript()).isNotNull();
        assertThat(saved.clientScript().script()).contains("Inspection");
        assertThat(saved.vantSchema().get("name").asText()).isEqualTo("Inspection");
        assertThat(saved.extractedSchema().isChildDoctype()).isFalse();

        assertThat(registry.find("Inspection"))
                .get()
                .extracting(definition -> definition.getRequiredField("url").fieldtype(),
                        definition -> definition.getRequiredField("customer").fieldtype())
                .containsExactly(BFieldType.DATA, BFieldType.LINK);
    }

    @Test
    void shouldExtractBackendContractFromRealVantSchema() throws Exception {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        ObjectMapper objectMapper = new ObjectMapper();
        BaobabDocTypeAuthoringService service = new BaobabDocTypeAuthoringService(
                new InMemoryBaobabDocTypeAuthoringStore(),
                registry,
                new BaobabExtractedSchemaMapper(),
                new BaobabAuthoringContractFactory(objectMapper),
                mock(BaobabGeneratorService.class),
                mock(WorkspaceBaobabDocumentBlueprintWriter.class),
                emptyAppResourceLoader(objectMapper),
                workspaceLocator(),
                ".baobab/test-runtime-schema");

        BaobabDocTypeAuthoringRecord saved = service.save(
                "WorkOrder",
                new BaobabDocTypeAuthoringRequest(
                        objectMapper.readTree("""
                                {
                                  "name": "WorkOrder",
                                  "module": "field_service",
                                  "is_child_doctype": false,
                                  "metadata": {
                                    "tenant_scoped": true,
                                    "autoname": "WO-{YYYY}-{#####}",
                                    "track_changes": true
                                  },
                                  "sections": [
                                    {
                                      "id": "section_identity",
                                      "columns": [
                                        {
                                          "id": "left",
                                          "fields": [
                                            {
                                              "id": "work-order-subject",
                                              "fieldname": "subject",
                                              "fieldtype": "Data",
                                              "label": "Subject",
                                              "mandatory": true,
                                              "indexed": true,
                                              "in_list_view": true
                                            },
                                            {
                                              "id": "work-order-technician",
                                              "fieldname": "assigned_technician",
                                              "fieldtype": "Link",
                                              "label": "Assigned Technician",
                                              "options": "Technician",
                                              "mandatory": true,
                                              "baobab": {
                                                "index": true,
                                                "virtual": false
                                              }
                                            },
                                            {
                                              "id": "work-order-json",
                                              "fieldname": "checklist_json",
                                              "fieldtype": "Table",
                                              "label": "Checklist JSON",
                                              "virtual": true
                                            }
                                          ]
                                        }
                                      ]
                                    }
                                  ],
                                  "client_script": "frm.on('refresh', () => {});"
                                }
                                """),
                        null,
                        null));

        assertThat(saved.clientScript()).isNotNull();
        assertThat(saved.clientScript().script()).contains("frm.on('refresh'");
        assertThat(saved.vantSchema().has("client_script")).isFalse();
        assertThat(saved.extractedSchema().module()).isEqualTo("field_service");
        assertThat(saved.extractedSchema().autoname()).isEqualTo("WO-{YYYY}-{#####}");
        assertThat(saved.extractedSchema().fields())
                .extracting(field -> field.fieldname() + ":" + field.fieldtype())
                .containsExactly(
                        "subject:Data",
                        "assigned_technician:Link",
                        "checklist_json:JSONTable");
    }

    private BaobabWorkspaceLocator workspaceLocator() throws Exception {
        Path workspaceRoot = tempDir.resolve("workspace");
        Files.createDirectories(workspaceRoot.resolve("baobab-apps"));
        Files.createDirectories(workspaceRoot.resolve("baobab-core"));
        Files.createDirectories(workspaceRoot.resolve("baobab-server"));

        BaobabBootstrapProperties properties = new BaobabBootstrapProperties();
        properties.setWorkspaceRoot(workspaceRoot.toString());
        return new BaobabWorkspaceLocator(properties);
    }

    private WorkspaceAppResourceLoader emptyAppResourceLoader(ObjectMapper objectMapper) throws Exception {
        WorkspaceAppResourceLoader loader = mock(WorkspaceAppResourceLoader.class);
        when(loader.findConfiguredAppModule(org.mockito.ArgumentMatchers.anyString())).thenReturn(java.util.Optional.empty());
        return loader;
    }
}

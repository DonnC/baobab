package com.baobab.server.authoring;

import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.schema.BaobabExtractedFieldContract;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabDocTypeAuthoringServiceTest {

    @Test
    void shouldSaveAuthoringPayloadAndRefreshRuntimeSchema() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        ObjectMapper objectMapper = new ObjectMapper();
        BaobabDocTypeAuthoringService service = new BaobabDocTypeAuthoringService(
                new InMemoryBaobabDocTypeAuthoringStore(),
                registry,
                new BaobabExtractedSchemaMapper(),
                objectMapper);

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
}

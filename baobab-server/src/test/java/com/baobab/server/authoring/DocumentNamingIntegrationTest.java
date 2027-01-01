package com.baobab.server.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.BaobabServerApplication;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** A document type is named from what people call it, and keeps that name. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DocumentNamingIntegrationTest {

    @MockitoBean private WorkspaceBaobabDocumentBlueprintWriter blueprintWriter;
    @MockitoSpyBean private BaobabGeneratorService generatorService;
    @Autowired private MockMvc mvc;
    @Autowired private BResourceRegistry registry;

    private final String word = "Naming" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).replaceAll("[0-9]", "x");

    @BeforeEach
    void setUp() throws Exception {
        doNothing().when(generatorService).generate(any(), anyString(), anyString());
    }

    @Test
    void theLabelNamesTheTypeAndItsTable() throws Exception {
        String label = word + " payment";
        String name = word + "Payment";
        save(label, label).andExpect(status().isOk())
                .andExpect(jsonPath("$.document_type").value(name))
                .andExpect(jsonPath("$.vant_schema.name").value(name))
                .andExpect(jsonPath("$.extracted_schema.resource_label").value(label));
        assertThat(registry.getRequired(name).tableName()).isEqualTo("tab" + name);
        assertThat(registry.getRequired(name).resourceLabel()).isEqualTo(label);
    }

    @Test
    void aDesignCannotRenameItsType() throws Exception {
        String name = word + "Receipt";
        save(name, name).andExpect(status().isOk());
        save(name, word + " voucher").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("keeps the name it was created with")));
    }

    private ResultActions save(String path, String designName) throws Exception {
        return mvc.perform(put("/api/core/document/{type}/authoring", path)
                .header("X-Baobab-Tenant", "tenant-alpha").header("X-Baobab-Actor", "developer@baobab.local")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        { "vant_schema": { "name": "%s", "module": "testapp", "description": "%s",
                          "sections": [{ "id": "main", "columns_count": 1, "columns": [{ "id": "c", "fields": [
                            { "id": "title", "fieldname": "title", "label": "Title", "fieldtype": "Data" } ] }] }] } }
                        """.formatted(designName, path)));
    }
}

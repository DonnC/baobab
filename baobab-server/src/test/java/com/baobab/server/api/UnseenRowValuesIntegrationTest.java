package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.BaobabFieldPolicy;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Saving a table never erases row values a field policy hid from the person saving it. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(UnseenRowValuesIntegrationTest.HideRowNotes.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UnseenRowValuesIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private DocumentService<BaobabDocument> documents;

    @TestConfiguration
    static class HideRowNotes {
        @Bean
        BaobabFieldPolicy hideSubTaskNotes() {
            return new BaobabFieldPolicy() {
                @Override
                @SuppressWarnings("unchecked")
                public void beforeResponse(String documentType, Map<String, Object> document) {
                    if ("Task".equals(documentType) && document.get("sub_task_items") instanceof List<?> rows)
                        rows.forEach(row -> { if (row instanceof Map<?, ?> cells) ((Map<String, Object>) cells).remove("notes"); });
                }
            };
        }
    }

    @Test
    void savingRowsBackKeepsWhatThePolicyHid() throws Exception {
        String created = mvc.perform(post("/api/document/Task").header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Rows\",\"sub_task_items\":[{\"title\":\"One\",\"status\":\"Todo\",\"notes\":\"KEEP-ME\"}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String name = JsonPath.read(created, "$.name");
        String shown = mvc.perform(get("/api/document/Task/" + name).header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> rows = JsonPath.read(shown, "$.sub_task_items");
        assertThat(rows).singleElement().satisfies(row -> assertThat(row).doesNotContainKey("notes"));
        rows.get(0).put("status", "Done");

        mvc.perform(put("/api/document/Task/" + name).header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(com.baobab.core.utils.BaobabJsonUtils.toJson(Map.of("sub_task_items", rows))))
                .andExpect(status().isOk());

        Map<String, Object> stored = TenantContext.callAs(TenantContext.system("default"),
                () -> documents.toDocumentMap("Task", documents.getDocument("Task", name).orElseThrow()));
        assertThat((List<Map<String, Object>>) stored.get("sub_task_items")).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("notes", "KEEP-ME").containsEntry("status", "Done"));
    }
}

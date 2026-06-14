package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "baobab.bootstrap.workspace=target/test-runtime-schema"
})
@ActiveProfiles("test")
class BaobabDocumentCrudIntegrationTest {

    @Autowired
    private DocumentService<BaobabDocument> documentService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldUpdateProjectWhenManagedTaskLinkIsBlank() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "tester", Set.of(), false));

        GenericDocument project = new GenericDocument();
        project.setResourceType("Project");
        documentService.hydrateDocument("Project", project, Map.of(
                "project_name", "Test Project",
                "status", "Draft"));
        BaobabDocument inserted = documentService.insert("Project", project);

        documentService.hydrateDocument("Project", inserted, Map.of(
                "project_name", "Test Project",
                "status", "Active",
                "task", ""));
        BaobabDocument updated = documentService.save(inserted);

        assertThat(updated.getData().get("task")).isNull();
        assertThat(documentService.getDocument("Project", updated.getName()))
                .isPresent()
                .get()
                .extracting(document -> document.getData().get("task"))
                .isNull();
    }

    @Test
    void shouldInsertTaskRecordFromGenericDeskPayload() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "tester", Set.of(), false));

        GenericDocument task = new GenericDocument();
        task.setResourceType("Task");
        documentService.hydrateDocument("Task", task, Map.of(
                "subject", "Desk-created task",
                "status", "Open",
                "priority", "Medium"));

        BaobabDocument saved = documentService.insert("Task", task);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getName()).isNotBlank();
        assertThat(saved.getData()).containsEntry("subject", "Desk-created task");
    }
}

package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "baobab.bootstrap.workspace=target/test-runtime-schema"
})
@ActiveProfiles("test")
class BaobabDocumentCrudIntegrationTest {

    @Autowired
    private DocumentService<BaobabDocument> documentService;

    @Autowired
    private HookManager hookManager;

    @Autowired
    private ApplicationContext applicationContext;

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

    @Test
    void shouldResolveManagedLinkByDocumentName() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "tester", Set.of(), false));

        GenericDocument project = new GenericDocument();
        project.setResourceType("Project");
        documentService.hydrateDocument("Project", project, Map.of(
                "project_name", "Project 2",
                "status", "Draft"));
        BaobabDocument savedProject = documentService.insert("Project", project);

        GenericDocument task = new GenericDocument();
        task.setResourceType("Task");
        documentService.hydrateDocument("Task", task, Map.of(
                "subject", "Task linked by name",
                "status", "Open",
                "priority", "Low",
                "project", savedProject.getName()));

        BaobabDocument savedTask = documentService.insert("Task", task);

        assertThat(savedTask.getData().get("project")).isEqualTo(savedProject.getId());
        assertThat(savedTask.getData().get("project")).isInstanceOf(UUID.class);
    }

    @Test
    void shouldRegisterInstalledAppHooksIntoRuntime() {
        assertThat(applicationContext.containsBean("taskDocumentListener")).isTrue();
        assertThat(applicationContext.containsBean("projectDocumentListener")).isTrue();
        assertThat(applicationContext.containsBean("taskHooks")).isTrue();
        // Only the installed reference app is required; no removed Loan Manager fixture.
        assertThat(hookManager.hasSyncHooks("Task", HookEvent.BEFORE_VALIDATE, HookEvent.BEFORE_SAVE)).isTrue();
        assertThat(hookManager.hasSyncHooks("Project", HookEvent.BEFORE_SAVE)).isTrue();
        assertThat(hookManager.hasHooks("Project", HookEvent.AFTER_SAVE)).isTrue();
    }

    @Test
    void shouldCallWhitelistedProjectMethod() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "tester", Set.of(), false));

        GenericDocument project = new GenericDocument();
        project.setResourceType("Project");
        documentService.hydrateDocument("Project", project, Map.of(
                "project_name", "Collections Project",
                "description", "Loan collections rollout",
                "status", "Draft"));
        BaobabDocument savedProject = documentService.insert("Project", project);

        Object result = documentService.callWhitelistedMethod(
                "activateFromDesk",
                savedProject,
                Map.of(
                        "actor", "developer@baobab.local",
                        "comment", "Activation approved from desk"));

        assertThat(result).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) result).get("status")).isEqualTo("Active");
        assertThat(documentService.getDocument("Project", savedProject.getName()))
                .get()
                .extracting(document -> documentService.toDocumentMap("Project", document).get("status"))
                .isEqualTo("Active");
    }
}

package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.realtime.RealtimeDispatchRequest;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.document.Project;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ProjectHooksTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldQueueCommentWhenPrimaryTaskChanges() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        ProjectDocumentListener hooks = new ProjectDocumentListener();
        Project oldProject = new Project();
        oldProject.setTask(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        Project project = new Project();
        project.setProjectName("Treasury migration");
        project.setTask(UUID.fromString("22222222-2222-2222-2222-222222222222"));

        HookContext context = HookContext.fromTenantContext(project, oldProject, HookEvent.BEFORE_SAVE, Map.of());
        hooks.onBeforeSave(context);

        assertThat(project.getPendingRelatedDocuments()).hasSize(1);
        assertThat(context.sharedState()).containsEntry("project.primaryTaskChanged", true);
    }

    @Test
    void shouldRejectInvalidProjectDates() {
        ProjectDocumentListener hooks = new ProjectDocumentListener();
        Project project = new Project();
        project.setStartDate(LocalDate.of(2026, 6, 10));
        project.setEndDate(LocalDate.of(2026, 6, 1));

        assertThatThrownBy(() -> hooks.onBeforeSave(HookContext.fromTenantContext(project, null, HookEvent.BEFORE_SAVE, Map.of())))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void shouldPublishRealtimeProjectActivity() {
        RealtimeService realtimeService = mock(RealtimeService.class);
        ProjectHooks hooks = new ProjectHooks(realtimeService);
        Project project = new Project();
        project.setResourceType("Project");
        project.setName("PRJ-001");
        project.setProjectName("Claims automation");
        project.setStatus("Active");

        hooks.publishProjectActivity(project, HookContext.fromTenantContext(Map.of()));

        verify(realtimeService).publish(argThat((RealtimeDispatchRequest request) -> request.document() == project
                && "project.saved".equals(request.category())
                && "Project updated".equals(request.title())
                && "Project Claims automation was saved.".equals(request.message())
                && "/desk/app/Project/PRJ-001".equals(request.actionUrl())
                && "Active".equals(request.payload().get("status"))
                && !request.payload().containsKey("task")));
    }

    @Test
    void shouldUseSharedStateAcrossProjectLifecyclePhases() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        ProjectDocumentListener hooks = new ProjectDocumentListener();
        Project oldProject = new Project();
        oldProject.setStatus("Draft");
        Project project = new Project();
        project.setStatus("Active");
        project.setProjectName("Treasury migration");

        HookContext context = HookContext.fromTenantContext(project, oldProject, HookEvent.BEFORE_SAVE, Map.of());
        hooks.onBeforeSave(context);
        hooks.onAfterSave(context.forEvent(HookEvent.AFTER_SAVE));

        assertThat(context.sharedState()).containsEntry("project.activatedNow", true);
        assertThat(project.getPendingRelatedDocuments()).hasSize(1);
    }
}

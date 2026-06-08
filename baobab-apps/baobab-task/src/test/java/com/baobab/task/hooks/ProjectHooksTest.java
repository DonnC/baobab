package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.document.Project;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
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
        RealtimeService realtimeService = mock(RealtimeService.class);
        ProjectHooks hooks = new ProjectHooks(realtimeService);
        Project oldProject = new Project();
        oldProject.setTask("TSK-2026-00001");
        Project project = new Project();
        project.setProjectName("Treasury migration");
        project.setTask("TSK-2026-00002");

        HookContext context = HookContext.fromTenantContext(project, oldProject, HookEvent.BEFORE_SAVE, Map.of());
        hooks.validateDatesAndAnnotatePrimaryTask(project, context);

        assertThat(project.getPendingRelatedDocuments()).hasSize(1);
    }

    @Test
    void shouldRejectInvalidProjectDates() {
        RealtimeService realtimeService = mock(RealtimeService.class);
        ProjectHooks hooks = new ProjectHooks(realtimeService);
        Project project = new Project();
        project.setStartDate(LocalDate.of(2026, 6, 10));
        project.setEndDate(LocalDate.of(2026, 6, 1));

        assertThatThrownBy(() -> hooks.validateDatesAndAnnotatePrimaryTask(project, HookContext.fromTenantContext(Map.of())))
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

        verify(realtimeService).publishDocumentEvent(eq(project), eq("project.saved"), eq("Project updated"),
                eq("Project Claims automation was saved."), eq("/desk/project/PRJ-001"),
                argThat(payload -> "Active".equals(payload.get("status")) && payload.containsKey("task") && payload.get("task") == null));
    }
}

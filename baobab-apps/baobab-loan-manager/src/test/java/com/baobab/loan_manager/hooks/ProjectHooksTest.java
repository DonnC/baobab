package com.baobab.loan_manager.hooks;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.loan_manager.service.LoanService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ProjectHooksTest {

    @Test
    void shouldReactToLoanOperationsProjectStatusTransitionWithoutTaskAppDependency() {
        LoanService loanService = mock(LoanService.class);
        RealtimeService realtimeService = mock(RealtimeService.class);
        ProjectHooks hooks = new ProjectHooks(loanService, realtimeService);

        GenericDocument oldProject = new GenericDocument();
        oldProject.setResourceType("Project");
        oldProject.setName("Collections Project");
        oldProject.getData().put("project_name", "Loan Collections Phase 1");
        oldProject.getData().put("status", "Planning");
        oldProject.getData().put("description", "Recovery workstream for delinquent loans");

        GenericDocument project = new GenericDocument();
        project.setResourceType("Project");
        project.setName("Collections Project");
        project.getData().put("project_name", "Loan Collections Phase 1");
        project.getData().put("status", "Active");
        project.getData().put("description", "Recovery workstream for delinquent loans");

        HookContext context = HookContext.fromTenantContext(project, oldProject, HookEvent.AFTER_SAVE, Map.of());

        hooks.observeTaskProjectLifecycle(project, context);

        verify(loanService).recordExternalProjectMilestone("Loan Collections Phase 1", "Active", context);
        verify(realtimeService).publish(any());
    }

    @Test
    void shouldIgnoreUnrelatedProjectChanges() {
        LoanService loanService = mock(LoanService.class);
        RealtimeService realtimeService = mock(RealtimeService.class);
        ProjectHooks hooks = new ProjectHooks(loanService, realtimeService);

        GenericDocument oldProject = new GenericDocument();
        oldProject.setResourceType("Project");
        oldProject.setName("Website Refresh");
        oldProject.getData().put("project_name", "Website Refresh");
        oldProject.getData().put("status", "Planning");

        GenericDocument project = new GenericDocument();
        project.setResourceType("Project");
        project.setName("Website Refresh");
        project.getData().put("project_name", "Website Refresh");
        project.getData().put("status", "Active");

        HookContext context = HookContext.fromTenantContext(project, oldProject, HookEvent.AFTER_SAVE, Map.of());

        hooks.observeTaskProjectLifecycle(project, context);

        verifyNoInteractions(loanService, realtimeService);
    }
}

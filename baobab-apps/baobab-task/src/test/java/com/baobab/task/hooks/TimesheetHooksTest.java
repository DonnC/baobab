package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.document.Project;
import com.baobab.task.document.Timesheet;
import com.baobab.task.live.TaskActivity;
import com.baobab.task.service.ProjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TimesheetHooksTest {

    private ProjectService projectService;
    private TimesheetHooks hooks;

    @BeforeEach
    void setUp() {
        projectService = mock(ProjectService.class);
        hooks = new TimesheetHooks(projectService, new TaskActivity());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldThrowExceptionWhenTimesheetDateIsBeforeProjectStart() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        Project project = new Project();
        UUID projectId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        project.setId(projectId);
        project.setName("P01");
        project.setStartDate(LocalDate.of(2026, 5, 1));
        project.setEndDate(LocalDate.of(2026, 5, 31));
        when(projectService.getDocument("Project", projectId.toString())).thenReturn(Optional.of(project));

        Timesheet timesheet = new Timesheet();
        timesheet.setProject(projectId);
        timesheet.setLogDate(LocalDate.of(2026, 4, 15));

        HookContext context = HookContext.fromTenantContext(timesheet, null, HookEvent.BEFORE_SAVE, Map.of());
        Exception ex = assertThrows(BaobabValidationException.class,
                () -> hooks.validateLoggedDateAgainstProjectWindow(timesheet, context));
        assertThat(ex.getMessage()).contains("Timesheet date cannot be before Project start date");
    }

    @Test
    void shouldThrowExceptionWhenTimesheetDateIsAfterProjectEnd() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        Project project = new Project();
        UUID projectId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        project.setId(projectId);
        project.setName("P01");
        project.setStartDate(LocalDate.of(2026, 5, 1));
        project.setEndDate(LocalDate.of(2026, 5, 31));
        when(projectService.getDocument("Project", projectId.toString())).thenReturn(Optional.of(project));

        Timesheet timesheet = new Timesheet();
        timesheet.setProject(projectId);
        timesheet.setLogDate(LocalDate.of(2026, 6, 1));

        HookContext context = HookContext.fromTenantContext(timesheet, null, HookEvent.BEFORE_SAVE, Map.of());
        Exception ex = assertThrows(BaobabValidationException.class,
                () -> hooks.validateLoggedDateAgainstProjectWindow(timesheet, context));
        assertThat(ex.getMessage()).contains("Timesheet date cannot be after Project end date");
    }

    @Test
    void shouldPassWhenTimesheetDateIsWithinProjectDates() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        Project project = new Project();
        UUID projectId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        project.setId(projectId);
        project.setName("P01");
        project.setStartDate(LocalDate.of(2026, 5, 1));
        project.setEndDate(LocalDate.of(2026, 5, 31));
        when(projectService.getDocument("Project", projectId.toString())).thenReturn(Optional.of(project));

        Timesheet timesheet = new Timesheet();
        timesheet.setProject(projectId);
        timesheet.setLogDate(LocalDate.of(2026, 5, 15));

        HookContext context = HookContext.fromTenantContext(timesheet, null, HookEvent.BEFORE_SAVE, Map.of());
        hooks.validateLoggedDateAgainstProjectWindow(timesheet, context);

        assertThat(context.sharedState()).containsEntry("timesheet.projectChecked", projectId);
    }
}

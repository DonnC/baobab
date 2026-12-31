package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.task.document.Project;
import com.baobab.task.document.Timesheet;
import com.baobab.task.service.ProjectService;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

@Component
public class TimesheetHooks {

    private final ProjectService projectService;
    private final com.baobab.task.live.TaskActivity activity;

    public TimesheetHooks(ProjectService projectService, com.baobab.task.live.TaskActivity activity) {
        this.projectService = projectService;
        this.activity = activity;
    }

    /** Hours logged on a project changed: its progress is counted again, once the save commits. */
    @BaobabHook(resource = "Timesheet", event = HookEvent.AFTER_SAVE)
    public void countProjectHoursAgain(Timesheet timesheet, HookContext context) {
        java.util.UUID project = timesheet.getProject();
        activity.afterTimesheetSave(context.userId(), project);
    }

    /**
     * A timesheet is submitted when its approval finishes, and cancelled when it was wrong: either way the project's
     * approved hours change. What ON_SUBMIT counts, ON_CANCEL takes back; here both count again from the records.
     */
    @BaobabHook(resource = "Timesheet", event = HookEvent.ON_SUBMIT)
    public void countApprovedHours(Timesheet timesheet, HookContext context) {
        activity.projectChanged(timesheet.getProject());
    }

    @BaobabHook(resource = "Timesheet", event = HookEvent.ON_CANCEL)
    public void dropCancelledHours(Timesheet timesheet, HookContext context) {
        activity.projectChanged(timesheet.getProject());
    }

    @BaobabHook(resource = "Timesheet", event = HookEvent.BEFORE_SAVE)
    public void validateLoggedDateAgainstProjectWindow(Timesheet timesheet, HookContext context) {
        UUID projectId = timesheet.getProject();
        LocalDate logDate = timesheet.getLogDate();

        if (projectId == null || logDate == null) {
            return;
        }

        Project project = projectService.getDocument("Project", projectId.toString()).orElse(null);
        if (project == null) {
            return;
        }

        LocalDate startDate = project.getStartDate();
        LocalDate endDate = project.getEndDate();

        if (startDate != null && logDate.isBefore(startDate)) {
            throw new BaobabValidationException(
                    "Timesheet date cannot be before Project start date (" + startDate + ")");
        }

        if (endDate != null && logDate.isAfter(endDate)) {
            throw new BaobabValidationException(
                    "Timesheet date cannot be after Project end date (" + endDate + ")");
        }

        context.sharedState().put("timesheet.projectChecked", project.getId());
    }
}

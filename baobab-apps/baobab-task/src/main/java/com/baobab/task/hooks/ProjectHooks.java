package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.task.document.Project;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class ProjectHooks {

    private final RealtimeService realtimeService;

    public ProjectHooks(RealtimeService realtimeService) {
        this.realtimeService = realtimeService;
    }

    @BaobabHook(resource = "Project", event = HookEvent.BEFORE_SAVE, order = 10)
    public void validateDatesAndAnnotatePrimaryTask(Project project, HookContext context) {
        if (project.getStartDate() != null
                && project.getEndDate() != null
                && project.getEndDate().isBefore(project.getStartDate())) {
            throw new BaobabValidationException("Project end date cannot be before the start date.");
        }

        if (context.hasChanged("task") && project.getTask() != null && !project.getTask().isBlank()) {
            project.addComment(
                    "Comment",
                    "Primary task was set to " + project.getTask() + ".",
                    context.userId() == null ? "system" : context.userId());
        }
    }

    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC, order = 50)
    public void publishProjectActivity(Project project, HookContext context) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", project.getStatus());
        payload.put("task", project.getTask());
        realtimeService.publishDocumentEvent(
                project,
                "project.saved",
                "Project updated",
                "Project " + project.getProjectName() + " was saved.",
                "/desk/project/" + project.getName(),
                payload);
    }
}

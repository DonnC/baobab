package com.baobab.task.hooks;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabDocumentListener;
import com.baobab.core.hooks.HookContext;
import com.baobab.task.document.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;


@Slf4j
@Component
public class ProjectDocumentListener implements BaobabDocumentListener<Project> {

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void onBeforeValidate(HookContext context) {
        Project project = context.doc(Project.class);
        if (project == null) {
            return;
        }
        if (project.getStatus() == null || project.getStatus().isBlank()) {
            project.setStatus("Draft");
        }

        if (project.getProjectName() != null) {
            project.setProjectName(project.getProjectName().trim());
        }
    }

    @Override
    public void onBeforeSave(HookContext context) {
        log.info("Project before-save {}", context);
        Project project = context.doc(Project.class);

        if (project == null) {
            return;
        }

        if (project.getStartDate() != null
                && project.getEndDate() != null
                && project.getEndDate().isBefore(project.getStartDate())) {
            throw new BaobabValidationException("Project end date cannot be before the start date.");
        }

        boolean primaryTaskChanged = context.hasChanged("task")
                && project.getTask() != null;
        context.sharedState().put("project.primaryTaskChanged", primaryTaskChanged);

        if (primaryTaskChanged) {
            // The link holds the task's id; people know it by its name, such as TSK-2026-00001.
            String taskId = project.getTask().toString();
            String taskReference = project.getTaskDoc() != null && project.getTaskDoc().getName() != null
                    ? project.getTaskDoc().getName()
                    : taskName(taskId);
            project.addComment(
                    "Comment",
                    "Primary task was set to " + taskReference + ".",
                    context.userId() == null ? "system" : context.userId());
        }

        if (context.hasChanged("status") && "Active".equalsIgnoreCase(project.getStatus())) {
            context.sharedState().put("project.activatedNow", true);
        }

        log.info("Project before-save completed {}", context);
    }

    private static String taskName(String taskId) {
        try {
            return Baobab.asSystem(() -> Baobab.get("Task", taskId).map(BaobabDocument::getName).orElse(taskId));
        } catch (IllegalStateException notRunning) {
            return taskId; // Outside a running server, such as in a unit test.
        }
    }

    @Override
    public void onAfterSave(HookContext context) {
        log.info("Project after-save {}", context);

        Project project = context.doc(Project.class);
        if (project == null) {
            return;
        }

        if (Boolean.TRUE.equals(context.sharedState().get("project.activatedNow"))) {
            project.addComment(
                    "Comment",
                    "Project entered Active status and is ready for execution tracking.",
                    context.userId() == null ? "system" : context.userId());
        }
    }
}

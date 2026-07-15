package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabDocumentListener;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.task.document.Project;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

@Slf4j
@Component
public class ProjectDocumentListener implements BaobabDocumentListener<Project> {

    @Autowired
    private BaobabExceptionLogger exceptionLogger;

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

        try {
            throw new BaobabValidationException("Flexing test project exception log");
        }

        catch (BaobabValidationException e) {
            exceptionLogger.logAsync(
                    BaobabExceptionLogger.ExceptionLogCommand.builder("Project manual hook failed")
                            .source("task")
                            .throwable(e)
                            .build()
            );

            exceptionLogger.logAsync(
                    BaobabExceptionLogger.ExceptionLogCommand.builder("Project before-save failed")
                            .source("task")
                            .errorCode("ERR-PROJECT-001")
                            .message("Testing out system exception log in ui")
                            .referenceDoctype("Project")
                            .referenceId(project.getId())
                            .throwable(e)
                            .snapshot(Map.of(
                                    "projectName", project.getProjectName(),
                                    "status", project.getStatus()))
                            .requestDetails(Map.of(
                                    "hook", "before_save",
                                    "listener", "ProjectDocumentListener"))
                            .build()
            );
        }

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
            String taskReference = project.getTaskDoc() != null && project.getTaskDoc().getName() != null
                    ? project.getTaskDoc().getName()
                    : project.getTask().toString();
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

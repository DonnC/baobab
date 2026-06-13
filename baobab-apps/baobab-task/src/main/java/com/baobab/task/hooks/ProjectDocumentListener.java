package com.baobab.task.hooks;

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
        log.debug("Calling before-save on project: {}", context);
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

        log.debug("Calling before-save [2] on project: {}", context);
    }

    @Override
    public void onAfterSave(HookContext context) {
        log.debug("Calling after-save on project: {}", context);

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

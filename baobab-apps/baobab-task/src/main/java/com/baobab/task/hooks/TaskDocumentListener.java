package com.baobab.task.hooks;


import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabDocumentListener;
import com.baobab.core.hooks.HookContext;
import com.baobab.task.document.Task;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashSet;
import java.util.Set;

@Component
public class TaskDocumentListener implements BaobabDocumentListener<Task> {

    private final com.baobab.task.live.TaskActivity activity;

    public TaskDocumentListener(com.baobab.task.live.TaskActivity activity) {
        this.activity = activity;
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void onBeforeValidate(HookContext context) {
        Task task = context.doc(Task.class);
        if (task == null) {
            return;
        }

        if (!StringUtils.hasText(task.getStatus())) {
            task.setStatus("Open");
        }
    }

    @Override
    public void onBeforeSave(HookContext context) {
        Task task = context.doc(Task.class);
        if (task == null) {
            return;
        }

        Set<String> seenTitles = new HashSet<>();
        task.getSubTaskItems().forEach(subTaskItem -> {
            if (!StringUtils.hasText(subTaskItem.getTitle())) {
                throw new BaobabValidationException("Every sub task item needs a title.");
            }
            if (!seenTitles.add(subTaskItem.getTitle().trim().toLowerCase())) {
                throw new BaobabValidationException("Sub task titles must be unique within a task.");
            }
            if (task.getDueDate() != null
                    && subTaskItem.getDueDate() != null
                    && subTaskItem.getDueDate().isAfter(task.getDueDate())) {
                throw TaskErrors.SUB_TASK_TOO_LATE.failure("Sub task due date cannot be after the parent task due date.");
            }
        });
        context.sharedState().put("task.subTaskCount", task.getSubTaskItems().size());

        if (context.hasChanged("status")
                && "Done".equalsIgnoreCase(task.getStatus())
                && StringUtils.hasText(task.getCompletionArtifactUrl())) {
            task.attachFile(
                    task.getName() + "-completion-artifact.txt",
                    task.getCompletionArtifactUrl(),
                    true);
            context.sharedState().put("task.completionArtifactQueued", true);
        }
    }

    @Override
    public void onAfterSave(HookContext context) {
        Task task = context.doc(Task.class);
        if (task == null) {
            return;
        }

        // Team numbers and project progress, once the save is committed (never after a rollback).
        boolean becameDone = context.hasChanged("status") && "Done".equalsIgnoreCase(task.getStatus());
        boolean projectWork = context.hasChanged("status") || context.hasChanged("project");
        String actor = context.userId();
        java.util.UUID assignee = task.getAssignedTo();
        java.util.UUID project = task.getProject();
        java.util.UUID earlierProject = context.oldValue("project", java.util.UUID.class);
        activity.afterTaskSave(actor, becameDone, assignee, project, projectWork, earlierProject);

        if (Boolean.TRUE.equals(context.sharedState().get("task.completionArtifactQueued"))) {
            task.addComment(
                    "Comment",
                    "Completion artifact was captured for this task.",
                    context.userId() == null ? "system" : context.userId());
        }
    }
}

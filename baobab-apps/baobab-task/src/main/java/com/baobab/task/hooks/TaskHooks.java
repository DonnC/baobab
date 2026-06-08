package com.baobab.task.hooks;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.task.document.Task;
import org.springframework.util.StringUtils;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

@Component
public class TaskHooks {

    private final TaskAssignmentNotifier taskAssignmentNotifier;

    public TaskHooks(TaskAssignmentNotifier taskAssignmentNotifier) {
        this.taskAssignmentNotifier = taskAssignmentNotifier;
    }

    @BaobabHook(resource = "Task", event = HookEvent.BEFORE_SAVE, order = 10)
    public void validateSubTasksAndQueueCompletionArtifact(Task task, HookContext context) {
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
                throw new BaobabValidationException("Sub task due date cannot be after the parent task due date.");
            }
        });

        if (context.hasChanged("status")
                && "Done".equalsIgnoreCase(task.getStatus())
                && StringUtils.hasText(task.getCompletionArtifactUrl())) {
            task.attachFile(
                    task.getName() + "-completion-artifact.txt",
                    task.getCompletionArtifactUrl(),
                    true);
        }
    }

    @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
    public void notifyAssigneeWhenAssignmentChanges(Task task, HookContext context) {
        if (!context.hasChanged("assigned_to") || task.getAssignedTo() == null || task.getAssignedTo().isBlank()) {
            return;
        }
        taskAssignmentNotifier.notifyAssignment(task, context.userId());
    }
}

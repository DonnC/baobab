package com.baobab.task.hooks;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookExecutionMode;
import com.baobab.task.document.Task;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class TaskHooks {

    private final TaskAssignmentNotifier taskAssignmentNotifier;

    public TaskHooks(TaskAssignmentNotifier taskAssignmentNotifier) {
        this.taskAssignmentNotifier = taskAssignmentNotifier;
    }

    @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
    public void notifyAssigneeWhenAssignmentChanges(Task task, HookContext context) {
        log.debug("Calling single hook after-save on task: {} | context: {}", task, context);
        if (!context.hasChanged("assigned_to") || task.getAssignedTo() == null || task.getAssignedTo().isBlank()) {
            return;
        }
        taskAssignmentNotifier.notifyAssignment(task, context.userId());
    }
}

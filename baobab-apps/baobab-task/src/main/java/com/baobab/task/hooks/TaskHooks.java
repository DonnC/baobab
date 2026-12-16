package com.baobab.task.hooks;

import com.baobab.core.Baobab;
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

    /** A step of the business, beside the field change Baobab records itself. It shows in the task's timeline. */
    @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE)
    public void recordCompletion(Task task, HookContext context) {
        if (context.hasChanged("status") && "Done".equalsIgnoreCase(task.getStatus())) {
            Baobab.activity().event("task.completed").about(task).label("Finished the task").record();
        }
    }

    @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
    public void notifyAssigneeWhenAssignmentChanges(Task task, HookContext context) {
        log.info("Task async hook observed save {}", context);
        if (!context.hasChanged("assigned_to") || task.getAssignedTo() == null) {
            return;
        }
        taskAssignmentNotifier.notifyAssignment(task, context.userId());
    }
}

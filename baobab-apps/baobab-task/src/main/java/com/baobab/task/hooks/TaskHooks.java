package com.baobab.task.hooks;

import com.baobab.core.Baobab;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.Recipient;
import com.baobab.task.document.Task;
import com.baobab.task.notification.TaskNotifications;
import org.springframework.stereotype.Component;

/** What happens because a task was saved. The task's own rules are in {@link TaskDocumentListener}. */
@Component
public class TaskHooks {

    private final BaobabNotifications notifications;

    public TaskHooks(BaobabNotifications notifications) {
        this.notifications = notifications;
    }

    /** A step of the business, beside the field change Baobab records itself. It shows in the task's timeline. */
    @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE)
    public void recordCompletion(Task task, HookContext context) {
        if (context.hasChanged("status") && "Done".equalsIgnoreCase(task.getStatus())) {
            Baobab.activity().event("task.completed").about(task).label("Finished the task").record();
        }
    }

    /** Recorded with the save and sent after it commits, so a refused save tells nobody. */
    @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE)
    public void notifyAssignee(Task task, HookContext context) {
        if (task.getAssignedTo() != null && context.hasChanged("assigned_to")) {
            notifications.notify(TaskNotifications.ASSIGNED).document(task).to(Recipient.field("assigned_to")).send();
        }
    }
}

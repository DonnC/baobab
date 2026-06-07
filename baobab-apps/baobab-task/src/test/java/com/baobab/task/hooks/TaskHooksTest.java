package com.baobab.task.hooks;

import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.document.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TaskHooksTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldNotifyWhenAssignmentChanges() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        TaskAssignmentNotifier notifier = mock(TaskAssignmentNotifier.class);
        TaskHooks hooks = new TaskHooks(notifier);

        Task oldTask = new Task();
        oldTask.setAssignedTo("user-old");

        Task task = new Task();
        task.setName("TSK-00001");
        task.setAssignedTo("user-new");

        HookContext context = HookContext.fromTenantContext(task, oldTask, HookEvent.AFTER_SAVE, Map.of());
        hooks.notifyAssigneeWhenAssignmentChanges(task, context);

        verify(notifier).notifyAssignment(task, "alice");
    }

    @Test
    void shouldSkipNotificationWhenAssignmentDidNotChange() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        TaskAssignmentNotifier notifier = mock(TaskAssignmentNotifier.class);
        TaskHooks hooks = new TaskHooks(notifier);

        Task oldTask = new Task();
        oldTask.setAssignedTo("user-a");

        Task task = new Task();
        task.setAssignedTo("user-a");

        HookContext context = HookContext.fromTenantContext(task, oldTask, HookEvent.AFTER_SAVE, Map.of());
        hooks.notifyAssigneeWhenAssignmentChanges(task, context);

        verifyNoInteractions(notifier);
    }
}

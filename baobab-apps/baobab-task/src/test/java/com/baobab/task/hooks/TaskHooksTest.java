package com.baobab.task.hooks;

import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.task.document.SubTaskItem;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.document.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    @Test
    void shouldQueueCompletionArtifactAsFileWhenTaskMovesToDone() {
        TaskAssignmentNotifier notifier = mock(TaskAssignmentNotifier.class);
        TaskHooks hooks = new TaskHooks(notifier);
        Task oldTask = new Task();
        oldTask.setStatus("Open");
        Task task = new Task();
        task.setName("TSK-00003");
        task.setStatus("Done");
        task.setCompletionArtifactUrl("s3://ops/tasks/TSK-00003-summary.txt");

        hooks.validateSubTasksAndQueueCompletionArtifact(task, HookContext.fromTenantContext(task, oldTask, HookEvent.BEFORE_SAVE, Map.of()));

        assertThat(task.getPendingRelatedDocuments()).hasSize(1);
    }

    @Test
    void shouldRejectDuplicateSubTaskTitles() {
        TaskAssignmentNotifier notifier = mock(TaskAssignmentNotifier.class);
        TaskHooks hooks = new TaskHooks(notifier);
        Task task = new Task();
        task.setDueDate(java.time.LocalDate.of(2026, 6, 30));
        SubTaskItem first = task.addSubTask("Review ledger extracts", "alice");
        first.setDueDate(java.time.LocalDate.of(2026, 6, 29));
        SubTaskItem duplicate = task.addSubTask("Review ledger extracts", "bob");
        duplicate.setDueDate(java.time.LocalDate.of(2026, 6, 28));

        assertThatThrownBy(() -> hooks.validateSubTasksAndQueueCompletionArtifact(task, HookContext.fromTenantContext(Map.of())))
                .isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);
    }
}

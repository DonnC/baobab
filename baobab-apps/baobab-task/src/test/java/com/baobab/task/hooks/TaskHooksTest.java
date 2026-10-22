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
import java.util.UUID;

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
        UUID oldAssignee = UUID.randomUUID();
        UUID newAssignee = UUID.randomUUID();

        Task oldTask = new Task();
        oldTask.setAssignedTo(oldAssignee);

        Task task = new Task();
        task.setName("TSK-00001");
        task.setAssignedTo(newAssignee);

        HookContext context = HookContext.fromTenantContext(task, oldTask, HookEvent.AFTER_SAVE, Map.of());
        hooks.notifyAssigneeWhenAssignmentChanges(task, context);

        verify(notifier).notifyAssignment(task, "alice");
    }

    @Test
    void shouldSkipNotificationWhenAssignmentDidNotChange() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        TaskAssignmentNotifier notifier = mock(TaskAssignmentNotifier.class);
        TaskHooks hooks = new TaskHooks(notifier);
        UUID assignee = UUID.randomUUID();

        Task oldTask = new Task();
        oldTask.setAssignedTo(assignee);

        Task task = new Task();
        task.setAssignedTo(assignee);

        HookContext context = HookContext.fromTenantContext(task, oldTask, HookEvent.AFTER_SAVE, Map.of());
        hooks.notifyAssigneeWhenAssignmentChanges(task, context);

        verifyNoInteractions(notifier);
    }

    @Test
    void shouldQueueCompletionArtifactAsFileWhenTaskMovesToDone() {
        TaskDocumentListener hooks = new TaskDocumentListener();
        Task oldTask = new Task();
        oldTask.setStatus("Open");
        Task task = new Task();
        task.setName("TSK-00003");
        task.setStatus("Done");
        task.setCompletionArtifactUrl("s3://ops/tasks/TSK-00003-summary.txt");

        HookContext context = HookContext.fromTenantContext(task, oldTask, HookEvent.BEFORE_SAVE, Map.of());
        hooks.onBeforeSave(context);

        assertThat(task.getPendingRelatedDocuments()).hasSize(1);
        assertThat(context.sharedState()).containsEntry("task.completionArtifactQueued", true);
    }

    @Test
    void shouldCarrySharedStateIntoAfterSaveLifecycleStep() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        TaskDocumentListener hooks = new TaskDocumentListener();
        Task oldTask = new Task();
        oldTask.setStatus("Open");
        Task task = new Task();
        task.setName("TSK-00004");
        task.setStatus("Done");
        task.setCompletionArtifactUrl("s3://ops/tasks/TSK-00004-summary.txt");

        HookContext context = HookContext.fromTenantContext(task, oldTask, HookEvent.BEFORE_SAVE, Map.of());
        hooks.onBeforeSave(context);
        hooks.onAfterSave(context.forEvent(HookEvent.AFTER_SAVE));

        assertThat(context.sharedState()).containsEntry("task.completionArtifactQueued", true);
        assertThat(task.getPendingRelatedDocuments()).hasSize(2);
    }

    @Test
    void shouldRejectDuplicateSubTaskTitles() {
        TaskDocumentListener hooks = new TaskDocumentListener();
        Task task = new Task();
        task.setDueDate(java.time.LocalDate.of(2026, 6, 30));
        var first = new com.baobab.task.document.SubTaskItem();
        first.setTitle("Review ledger extracts");
        first.setAssignedTo(UUID.randomUUID());
        first.setDueDate(java.time.LocalDate.of(2026, 6, 29));
        task.getSubTaskItems().add(first);
        var duplicate = new com.baobab.task.document.SubTaskItem();
        duplicate.setTitle("Review ledger extracts");
        duplicate.setAssignedTo(UUID.randomUUID());
        duplicate.setDueDate(java.time.LocalDate.of(2026, 6, 28));
        task.getSubTaskItems().add(duplicate);

        assertThatThrownBy(() -> hooks.onBeforeSave(HookContext.fromTenantContext(task, null, HookEvent.BEFORE_SAVE, Map.of())))
                .isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);
    }
}

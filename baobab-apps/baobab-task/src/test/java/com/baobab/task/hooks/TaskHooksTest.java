package com.baobab.task.hooks;

import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.notification.NotificationRequest;
import com.baobab.core.notification.Recipient;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.document.Task;
import static com.baobab.task.notification.SentNotifications.collecting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskHooksTest {
    /** Team numbers and project progress need a running server; these tests only check the hooks' own rules. */
    private static final com.baobab.task.live.TaskActivity QUIET = new com.baobab.task.live.TaskActivity() {
        @Override
        public void afterTaskSave(String actor, boolean becameDone, java.util.UUID assignee, java.util.UUID project,
                                  boolean projectWorkChanged, java.util.UUID earlierProject) {
        }
    };


    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void tellsTheNewAssignee() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        List<NotificationRequest> sent = new ArrayList<>();
        Task task = assignedTo(UUID.randomUUID());

        new TaskHooks(collecting(sent)).notifyAssignee(task,
                HookContext.fromTenantContext(task, assignedTo(UUID.randomUUID()), HookEvent.AFTER_SAVE, Map.of()));

        assertThat(sent).singleElement().satisfies(request -> {
            assertThat(request.event()).isEqualTo("task.assigned");
            assertThat(request.recipients()).containsExactly(Recipient.field("assigned_to"));
        });
    }

    @Test
    void tellsNobodyWhenTheAssigneeStays() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        List<NotificationRequest> sent = new ArrayList<>();
        UUID assignee = UUID.randomUUID();
        Task task = assignedTo(assignee);

        new TaskHooks(collecting(sent)).notifyAssignee(task,
                HookContext.fromTenantContext(task, assignedTo(assignee), HookEvent.AFTER_SAVE, Map.of()));

        assertThat(sent).isEmpty();
    }

    private static Task assignedTo(UUID user) {
        Task task = new Task();
        task.setResourceType("Task");
        task.setName("TSK-00001");
        task.setAssignedTo(user);
        return task;
    }

    @Test
    void shouldQueueCompletionArtifactAsFileWhenTaskMovesToDone() {
        TaskDocumentListener hooks = new TaskDocumentListener(QUIET);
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
        TaskDocumentListener hooks = new TaskDocumentListener(QUIET);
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
        TaskDocumentListener hooks = new TaskDocumentListener(QUIET);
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

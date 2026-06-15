package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HookManagerTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldExecuteSyncHookWithRichContext() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        HookManager hookManager = new HookManager();
        SampleDocument current = new SampleDocument();
        current.setName("TASK-0002");
        current.setTitle("Updated");
        current.getData().put("notes", "new notes");

        SampleDocument previous = new SampleDocument();
        previous.setName("TASK-0001");
        previous.setTitle("Draft");
        previous.getData().put("notes", "old notes");

        AtomicReference<String> seenUser = new AtomicReference<>();
        AtomicReference<String> seenTenant = new AtomicReference<>();
        AtomicBoolean titleChanged = new AtomicBoolean();
        AtomicBoolean notesChanged = new AtomicBoolean();

        hookManager.register("Task", HookEvent.BEFORE_SAVE, (doc, context) -> {
            seenUser.set(context.userId());
            seenTenant.set(context.tenantId());
            titleChanged.set(context.hasChanged("title"));
            notesChanged.set(context.hasChanged("notes"));
            context.sharedState().put("validated", true);
            doc.getData().put("hookTouched", true);
        });

        HookContext context = HookContext.fromTenantContext(
                current,
                previous,
                HookEvent.BEFORE_SAVE,
                Map.of("documentType", "Task"));

        hookManager.execute("Task", HookEvent.BEFORE_SAVE, current, context);

        assertThat(seenUser.get()).isEqualTo("alice");
        assertThat(seenTenant.get()).isEqualTo("tenant-a");
        assertThat(titleChanged.get()).isTrue();
        assertThat(notesChanged.get()).isTrue();
        assertThat(context.sharedState()).containsEntry("validated", true);
        assertThat(current.getData()).containsEntry("hookTouched", true);
    }

    @Test
    void shouldRenderLogFriendlyHookContextSummary() {
        SampleDocument current = new SampleDocument();
        current.setResourceType("Task");
        current.setName("TASK-0002");
        current.setTitle("Updated");

        SampleDocument previous = new SampleDocument();
        previous.setName("TASK-0001");
        previous.setTitle("Draft");

        HookContext context = HookContext.fromTenantContext(
                current,
                previous,
                HookEvent.AFTER_SAVE,
                Map.of("documentType", "Task"));
        context.sharedState().put("validated", true);

        assertThat(context.value("title", String.class)).isEqualTo("Updated");
        assertThat(context.oldValue("title", String.class)).isEqualTo("Draft");
        assertThat(context.toString())
                .contains("event=AFTER_SAVE")
                .contains("documentType='Task'")
                .contains("documentName='TASK-0002'")
                .contains("oldDocumentName='TASK-0001'")
                .contains("sharedKeys=[validated]");
    }

    @Test
    void shouldHaltOnSyncHookFailure() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        HookManager hookManager = new HookManager();
        GenericDocument document = new GenericDocument();

        hookManager.register("Task", HookEvent.BEFORE_SAVE, (doc, context) -> {
            throw new IllegalStateException("validation failed");
        });

        assertThatThrownBy(() -> hookManager.fire("Task", HookEvent.BEFORE_SAVE, document, null))
                .isInstanceOf(HookExecutionException.class)
                .hasMessageContaining("Task")
                .hasRootCauseMessage("validation failed");
    }

    @Test
    void shouldRunAsyncHooksWithoutBlockingLifecycleOnFailure() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));
        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(Runnable::run);
        HookManager hookManager = new HookManager(dispatcher);
        GenericDocument document = new GenericDocument();
        AtomicBoolean syncSeen = new AtomicBoolean();
        AtomicBoolean asyncSeen = new AtomicBoolean();

        hookManager.register("Task", HookEvent.AFTER_SAVE, (doc, context) -> syncSeen.set(true));
        hookManager.registerAsync("Task", HookEvent.AFTER_SAVE, (doc, context) -> {
            asyncSeen.set(true);
            assertThat(TenantContext.requireCurrent().tenantId()).isEqualTo("tenant-a");
            throw new IllegalStateException("notification channel unavailable");
        });

        hookManager.fire("Task", HookEvent.AFTER_SAVE, document, null);

        assertThat(syncSeen.get()).isTrue();
        assertThat(asyncSeen.get()).isTrue();
    }

    @Test
    void shouldRejectAsyncHooksForBeforeEvents() {
        HookManager hookManager = new HookManager();

        assertThatThrownBy(() -> hookManager.registerAsync("Task", HookEvent.BEFORE_SAVE, (doc, context) -> {
        }))
                .isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("AFTER_*");
    }

    @Test
    void shouldRunHooksInOrderThenRegistrationSequence() {
        HookManager hookManager = new HookManager();
        GenericDocument document = new GenericDocument();
        List<String> seen = new ArrayList<>();

        hookManager.register("Task", HookEvent.BEFORE_SAVE, 20, (doc, context) -> seen.add("third"));
        hookManager.register("Task", HookEvent.BEFORE_SAVE, 5, (doc, context) -> seen.add("first"));
        hookManager.register("Task", HookEvent.BEFORE_SAVE, 5, (doc, context) -> seen.add("second"));

        hookManager.fire("Task", HookEvent.BEFORE_SAVE, document, null);

        assertThat(seen).containsExactly("first", "second", "third");
    }

    @Test
    void shouldRunDocumentListenersBeforeAnnotatedHooks() {
        HookManager hookManager = new HookManager();
        GenericDocument document = new GenericDocument();
        List<String> seen = new ArrayList<>();

        hookManager.register("Task", HookEvent.BEFORE_SAVE, 1, (doc, context) -> seen.add("annotated"));
        hookManager.registerDocumentListener("Task", HookEvent.BEFORE_SAVE, 100, (doc, context) -> seen.add("listener"),
                "TaskLifecycle#onBeforeSave");

        hookManager.fire("Task", HookEvent.BEFORE_SAVE, document, null);

        assertThat(seen).containsExactly("listener", "annotated");
    }

    private static final class SampleDocument extends BaobabDocument {
        private String title;

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }
    }
}

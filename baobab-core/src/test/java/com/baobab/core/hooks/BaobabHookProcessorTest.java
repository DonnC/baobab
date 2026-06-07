package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabHookProcessorTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldRegisterAnnotatedSyncAndAsyncHookMethods() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(Runnable::run);
        HookManager hookManager = new HookManager(dispatcher);
        BaobabHookProcessor processor = new BaobabHookProcessor(hookManager);
        AnnotatedHooks hooks = new AnnotatedHooks();
        HookedDocument document = new HookedDocument();
        document.setStatus("Approved");

        processor.postProcessAfterInitialization(hooks, "annotatedHooks");

        hookManager.fire("Task", HookEvent.BEFORE_SAVE, document, null);
        hookManager.fire("Task", HookEvent.AFTER_SAVE, document, null);

        assertThat(hooks.beforeSaveSeen).isTrue();
        assertThat(hooks.afterSaveSeen).isTrue();
    }

    private static final class AnnotatedHooks {
        private final AtomicBoolean beforeSaveSeen = new AtomicBoolean();
        private final AtomicBoolean afterSaveSeen = new AtomicBoolean();

        @BaobabHook(resource = "Task", event = HookEvent.BEFORE_SAVE)
        public void beforeSave(HookedDocument document, HookContext context) {
            beforeSaveSeen.set(context.hasChanged("status"));
        }

        @BaobabHook(resource = "Task", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
        public void afterSave(HookContext context) {
            afterSaveSeen.set(context.doc(HookedDocument.class) != null);
        }
    }

    private static final class HookedDocument extends BaobabDocument {
        private String status;

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }
    }
}

package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabHookInvocationException;
import com.baobab.core.exception.ErrorCode;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Set;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
        BaobabHookProcessor processor = new BaobabHookProcessor(provider(hookManager));
        AnnotatedHooks hooks = new AnnotatedHooks();
        HookedDocument document = new HookedDocument();
        document.setStatus("Approved");

        processor.postProcessAfterInitialization(hooks, "annotatedHooks");

        hookManager.fire("Task", HookEvent.BEFORE_SAVE, document, null);
        hookManager.fire("Task", HookEvent.AFTER_SAVE, document, null);

        assertThat(hooks.beforeSaveSeen).isTrue();
        assertThat(hooks.afterSaveSeen).isTrue();
    }

    @Test
    void shouldHonorAnnotatedHookOrder() {
        HookManager hookManager = new HookManager();
        BaobabHookProcessor processor = new BaobabHookProcessor(provider(hookManager));
        OrderedHooks hooks = new OrderedHooks();

        processor.postProcessAfterInitialization(hooks, "orderedHooks");
        hookManager.fire("Task", HookEvent.BEFORE_SAVE, new HookedDocument(), null);

        assertThat(hooks.seen).containsExactly("first", "second");
    }

    @Test
    void aRefusalReachesTheCallerAsItWasThrownAndAnyOtherFailureIsWrapped() {
        HookManager hookManager = new HookManager();
        RefusingHooks hooks = new RefusingHooks();
        new BaobabHookProcessor(provider(hookManager)).postProcessAfterInitialization(hooks, "refusingHooks");

        hooks.failure = new ErrorCode("LOAN-10", "OVER_LIMIT", 400, "Over the limit.", "Lower it.").failure("Stop at 500.");
        assertThatThrownBy(() -> hookManager.fire("Task", HookEvent.BEFORE_SAVE, new HookedDocument(), null)).isSameAs(hooks.failure);

        hooks.failure = new IllegalStateException("broken");
        assertThatThrownBy(() -> hookManager.fire("Task", HookEvent.BEFORE_SAVE, new HookedDocument(), null))
                .isInstanceOf(BaobabHookInvocationException.class);
    }

    private static final class RefusingHooks {
        private RuntimeException failure;

        @BaobabHook(resource = "Task", event = HookEvent.BEFORE_SAVE)
        public void refuse(HookContext context) {
            throw failure;
        }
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

    private static final class OrderedHooks {
        private final List<String> seen = new ArrayList<>();

        @BaobabHook(resource = "Task", event = HookEvent.BEFORE_SAVE, order = 10)
        public void second(HookContext context) {
            seen.add("second");
        }

        @BaobabHook(resource = "Task", event = HookEvent.BEFORE_SAVE, order = 1)
        public void first(HookContext context) {
            seen.add("first");
        }
    }

    private ObjectProvider<HookManager> provider(HookManager hookManager) {
        ObjectProvider<HookManager> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(hookManager);
        return provider;
    }
}

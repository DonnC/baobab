package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BaobabDocumentListenerProcessorTest {

    @Test
    void shouldRegisterOverriddenLifecycleMethodsForResolvedDocumentType() {
        HookManager hookManager = new HookManager();
        BaobabDocumentListenerProcessor processor = new BaobabDocumentListenerProcessor(provider(hookManager));
        TaskLifecycle listener = new TaskLifecycle();
        HookedDocument document = new HookedDocument();

        processor.postProcessAfterInitialization(listener, "taskLifecycle");
        hookManager.fire("HookedDocument", HookEvent.BEFORE_SAVE, document, null);
        hookManager.fire("HookedDocument", HookEvent.AFTER_SAVE, document, null);

        assertThat(listener.seen).containsExactly("before", "after");
    }

    @Test
    void shouldExecuteListenerBeforeAnnotatedHookRegardlessOfOrderNumber() {
        HookManager hookManager = new HookManager();
        BaobabDocumentListenerProcessor listenerProcessor = new BaobabDocumentListenerProcessor(provider(hookManager));
        BaobabHookProcessor hookProcessor = new BaobabHookProcessor(provider(hookManager));
        List<String> seen = new ArrayList<>();
        OrderedTaskLifecycle listener = new OrderedTaskLifecycle(seen);
        OrderedHooks hooks = new OrderedHooks(seen);

        listenerProcessor.postProcessAfterInitialization(listener, "orderedTaskLifecycle");
        hookProcessor.postProcessAfterInitialization(hooks, "orderedHooks");

        hookManager.fire("HookedDocument", HookEvent.BEFORE_SAVE, new HookedDocument(), null);

        assertThat(seen).containsExactly("listener", "annotated");
    }

    private static final class HookedDocument extends BaobabDocument {
    }

    private static final class TaskLifecycle implements BaobabDocumentListener<HookedDocument> {
        private final List<String> seen = new ArrayList<>();

        @Override
        public void onBeforeSave(HookContext context) {
            seen.add("before");
        }

        @Override
        public void onAfterSave(HookContext context) {
            seen.add("after");
        }
    }

    private static final class OrderedTaskLifecycle implements BaobabDocumentListener<HookedDocument> {
        private final List<String> seen;

        private OrderedTaskLifecycle(List<String> seen) {
            this.seen = seen;
        }

        @Override
        public int order() {
            return 100;
        }

        @Override
        public void onBeforeSave(HookContext context) {
            seen.add("listener");
        }
    }

    private static final class OrderedHooks {
        private final List<String> seen;

        private OrderedHooks(List<String> seen) {
            this.seen = seen;
        }

        @BaobabHook(resource = "HookedDocument", event = HookEvent.BEFORE_SAVE, order = 1)
        public void beforeSave(HookContext context) {
            seen.add("annotated");
        }
    }

    private ObjectProvider<HookManager> provider(HookManager hookManager) {
        ObjectProvider<HookManager> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(hookManager);
        return provider;
    }
}

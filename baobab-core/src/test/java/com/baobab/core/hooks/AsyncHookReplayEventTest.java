package com.baobab.core.hooks;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.job.JobManager;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.service.DocumentService;
import com.baobab.core.security.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

/** A hook that waited as a background job sees the same event it would have seen at once. */
class AsyncHookReplayEventTest {
    static GenericDocument doc(String state) {
        var d = new GenericDocument();
        d.setResourceType("Invoice");
        d.setName("INV-1");
        d.setData(new LinkedHashMap<>(Map.of("status", state)));
        return d;
    }

    @SuppressWarnings("unchecked")
    static <T> ObjectProvider<T> provider(T value) {
        var p = mock(ObjectProvider.class);
        when(p.getObject()).thenReturn(value);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aHookThatWaitedSeesTheSavedRecordAndItsPreviousVersion() {
        var hooks = new HookManager();
        var dispatcher = new AsyncHookDispatcher(Runnable::run);
        var seen = new ArrayList<String>();
        hooks.registerAsync("Invoice", HookEvent.AFTER_SAVE, (d, c) -> seen.add(c.value("status", String.class)
                + "/old=" + c.oldValue("status", String.class) + "/" + c.metadata().get("replayed")));
        var registration = hooks.asyncRegistration("Invoice", HookEvent.AFTER_SAVE, "Invoice.AFTER_SAVE").orElseThrow();
        var service = mock(DocumentService.class);
        // The record moved on to Done before the job ran; the hook must still see the Active save.
        when(service.getDocument("Invoice", "INV-1")).thenReturn(Optional.of(doc("Done")));
        when(service.storedSnapshot(eq("Invoice"), any())).thenAnswer(i -> ((GenericDocument) i.getArgument(1)).getData().get("status"));
        when(service.fromStoredSnapshot(eq("Invoice"), anyString())).thenAnswer(i -> doc(i.getArgument(1)));
        var registry = mock(DocumentServiceRegistry.class);
        when(registry.getServiceByName("Invoice")).thenReturn(Optional.of(service));
        var jobs = mock(JobManager.class);
        var queued = new AtomicReference<Map<String, Object>>();
        when(jobs.enqueue(anyString(), anyString(), anyMap(), any())).thenAnswer(i -> { queued.set(i.getArgument(2)); return "job"; });
        var replay = new AsyncHookReplay(provider(hooks), provider(dispatcher), provider(registry), provider(jobs));
        TenantContext.runAs(TenantContext.system("acme"), () -> {
            var event = doc("Active");
            var context = HookContext.fromTenantContext(event, doc("Planning"), HookEvent.AFTER_SAVE, Map.of());
            replay.move(registration, event, context);
            replay.replay(queued.get());
        });
        assertThat(seen).containsExactly("Active/old=Planning/event");
    }
}

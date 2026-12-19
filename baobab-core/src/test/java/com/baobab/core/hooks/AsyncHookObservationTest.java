package com.baobab.core.hooks;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.utils.BaobabConstants;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class AsyncHookObservationTest {

    @Test
    void aHookOnAnotherThreadStaysInTheTraceOfItsSave() {
        List<Observation.Context> finished = new CopyOnWriteArrayList<>();
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override public void onStop(Observation.Context context) { finished.add(context); }
            @Override public boolean supportsContext(Observation.Context context) { return true; }
        });
        Observation save = Observation.start("save", registry);
        IllegalStateException failure = new IllegalStateException("The bank said no");
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            AsyncHookDispatcher dispatcher = new AsyncHookDispatcher(executor);
            dispatcher.setObservations(registry);
            HookRegistration hook = new HookRegistration("Task", HookEvent.AFTER_SAVE, HookSource.values()[0],
                    HookExecutionMode.values()[0], (document, context) -> { throw failure; }, "TaskHooks.tellTheBank", 0, 0);
            save.scoped(() -> dispatcher.dispatch(List.of(hook), new GenericDocument(), HookContext.fromTenantContext(Map.of())));
        }
        assertEquals(1, finished.size());
        Observation.Context hook = finished.getFirst();
        assertEquals(BaobabConstants.Metrics.HOOK_OBSERVATION, hook.getName());
        assertEquals("Task", hook.getLowCardinalityKeyValue("resource").getValue());
        assertSame(save, hook.getParentObservation());
        assertSame(failure, hook.getError());
    }
}

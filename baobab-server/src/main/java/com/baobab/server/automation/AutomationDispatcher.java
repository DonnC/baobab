package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import com.baobab.core.utils.BaobabMdcScope;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import java.util.*;
import java.util.concurrent.*;

/** Bounded execution with durable discovery. A lost process never makes an uncertain write retryable. */
public final class AutomationDispatcher implements AutoCloseable {
    private final JdbcAutomationStore store;
    private final AutomationEngine engine;
    private final NativeAutomationExecutor nativeExecutor;
    private final Map<String, AutomationDelivery> destinations;
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final List<ThreadPoolExecutor> slots;
    private Runnable beforeScan = () -> {};
    private BooleanSupplier executionAllowed = () -> true;
    public void beforeScan(Runnable action) { beforeScan = action; }
    public void executionAllowed(BooleanSupplier allowed) { executionAllowed = allowed; }
    private final ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "automation-scan"));

    public AutomationDispatcher(JdbcAutomationStore store, AutomationEngine engine, NativeAutomationExecutor nativeExecutor,
                                List<AutomationDelivery> destinations, int concurrency) {
        if (concurrency < 1 || concurrency > 64) throw new IllegalArgumentException("Automation concurrency must be 1..64");
        this.store = store; this.engine = engine; this.nativeExecutor = nativeExecutor;
        this.destinations = destinations.stream().collect(Collectors.toUnmodifiableMap(AutomationDelivery::destination, d -> d));
        var workers = new ArrayList<ThreadPoolExecutor>();
        for (int slot = 0; slot < concurrency; slot++) {
            final int index = slot;
            workers.add(new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1),
                r -> daemon(r, "automation-slot-" + index), new ThreadPoolExecutor.AbortPolicy()));
        }
        slots = List.copyOf(workers);
    }
    public void start(long intervalMs) {
        if (intervalMs < 100) throw new IllegalArgumentException("Scan interval must be at least 100ms");
        scanner.scheduleWithFixedDelay(this::safeTick, 0, intervalMs, TimeUnit.MILLISECONDS);
    }
    private void safeTick() {
        try { tick(); } catch (RuntimeException failure) {
            LoggerFactory.getLogger(getClass()).warn("Automation discovery failed ({})", failure.getClass().getSimpleName());
        }
    }
    public void tick() {
        if (!executionAllowed.getAsBoolean()) return;
        beforeScan.run();
        // Only runs with something due now: idle, paused and waiting runs cost nothing until their time comes.
        for (var due : store.due(nativeExecutor.implementations(), destinations.keySet(), 200)) {
            if (!inFlight.add(due.id())) continue;
            // Stable slot routing also preserves thread-affine browser/desktop sessions across visits.
            var slot = slots.get(Math.floorMod(due.id().hashCode(), slots.size()));
            try { slot.execute(() -> {
                try {
                    // No system-role escalation. App entry points must enforce their own execution authority.
                    var identity = new TenantExecution(due.tenant(), due.actor(), Set.of(), false);
                    try (var logs = BaobabMdcScope.execution(identity, "automation:" + due.id())) {
                        TenantContext.runAs(identity, () -> process(due.id()));
                    }
                } catch (RuntimeException failure) {
                    LoggerFactory.getLogger(getClass()).debug("Automation visit deferred ({})", failure.getClass().getSimpleName());
                } finally { inFlight.remove(due.id()); }
            }); } catch (RejectedExecutionException full) { inFlight.remove(due.id()); }
        }
    }
    private void process(String id) {
        if (!executionAllowed.getAsBoolean()) return;
        var run = engine.expire(id);
        run = engine.wake(id);
        if ((run.state == AutomationRun.State.READY || run.state == AutomationRun.State.QUIESCING) && nativeExecutor.canExecute(run)) {
            nativeExecutor.execute(id);
            run = engine.get(id);
        }
        for (var intent : run.deliveries) {
            var destination = destinations.get(intent.destination());
            if (destination == null || intent.state().equals("DELIVERED") || intent.state().equals("FAILED")) continue;
            String owner = UUID.randomUUID().toString();
            try { engine.claimDelivery(id, intent.id(), owner, 300); }
            catch (IllegalStateException unavailable) { continue; }
            boolean success = false;
            try { destination.deliver(intent.id(), intent.payload()); success = true; }
            catch (Exception failure) { /* Payloads and credentials must not enter framework logs. */ }
            engine.settleDelivery(id, intent.id(), owner, success);
        }
    }
    public int inFlight() { return inFlight.size(); }
    @Override public void close() {
        scanner.shutdownNow(); slots.forEach(ThreadPoolExecutor::shutdown);
        // Do not forge successful cleanup for an interrupted or uncooperative handler.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            for (var slot : slots) if (!slot.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) slot.shutdownNow();
        } catch (InterruptedException interrupted) { slots.forEach(ThreadPoolExecutor::shutdownNow); Thread.currentThread().interrupt(); }
    }
    private static Thread daemon(Runnable r, String name) { var thread = new Thread(r, name); thread.setDaemon(true); return thread; }
}

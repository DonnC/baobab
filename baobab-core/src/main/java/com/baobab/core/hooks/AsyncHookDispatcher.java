package com.baobab.core.hooks;

import com.baobab.core.async.BaobabAsync;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabAsyncException;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.Executor;

@Component
@Slf4j
public class AsyncHookDispatcher {

    /** Hooks may run this long; longer work is a background job. */
    static final Duration HOOK_LIMIT = Duration.ofMinutes(10);
    /**
     * Hooks waiting in memory before the next ones wait as background jobs instead. Few enough that a restart loses
     * little, and well under the server's background limit, so a hook backlog never refuses other background work.
     */
    static final int MAX_WAITING = 200;

    /** Hooks queued in memory and not yet started: handed to background jobs if the server stops first. */
    private final Map<Long, Waiting> waiting = new ConcurrentHashMap<>();
    private final AtomicLong waitingIds = new AtomicLong();

    private record Waiting(HookRegistration registration, BaobabDocument document, HookContext context,
                           AtomicBoolean taken) {
    }

    /** Runs hooks through {@code Baobab.async()} on the server; tests hand an executor instead. */
    private final BaobabAsync async;
    private final Executor executor;
    private ObjectProvider<AsyncHookReplay> replay;
    private final BaobabMetrics metrics;
    // Looked up lazily: the logger's own document service depends on the hook machinery.
    private final ObjectProvider<BaobabExceptionLogger> exceptionLogger;

    private ObservationRegistry observations = ObservationRegistry.NOOP;

    /** For tests: hooks run on {@code executor}, such as {@code Runnable::run}. */
    public AsyncHookDispatcher(Executor executor) {
        this(executor, null, null);
    }

    public AsyncHookDispatcher(Executor executor, BaobabMetrics metrics) {
        this(executor, metrics, null);
    }

    public AsyncHookDispatcher(Executor executor, BaobabMetrics metrics, ObjectProvider<BaobabExceptionLogger> exceptionLogger) {
        this.async = null;
        this.executor = executor;
        this.metrics = metrics;
        this.exceptionLogger = exceptionLogger;
    }

    @Autowired
    public AsyncHookDispatcher(BaobabAsync async, BaobabMetrics metrics,
                               ObjectProvider<BaobabExceptionLogger> exceptionLogger) {
        this.async = async;
        this.executor = null;
        this.metrics = metrics;
        this.exceptionLogger = exceptionLogger;
    }

    @Autowired(required = false)
    public void setObservations(ObservationRegistry observations) {
        this.observations = observations;
    }

    public void dispatch(List<HookRegistration> registrations, BaobabDocument document, HookContext context) {
        if (registrations == null || registrations.isEmpty()) {
            return;
        }

        // The hook runs on another thread but belongs to the trace of the save that caused it.
        Observation cause = observations.getCurrentObservation();
        for (HookRegistration registration : registrations) {
            CommittedEffects.run(() -> start(registration, document, context, cause));
        }
    }

    /**
     * The save is committed when this runs, so a full server skips the hook and puts it in the Exception Log rather
     * than running it on the request's thread or failing the save. A hook that must run is a background job.
     */
    private void start(HookRegistration registration, BaobabDocument document, HookContext context, Observation cause) {
        if (async == null) {
            executor.execute(() -> runRegistration(registration, document, context, cause));
            return;
        }
        if (async.waiting("hooks") >= MAX_WAITING) {
            moveOrRun(registration, document, context, cause);
            return;
        }
        long id = waitingIds.incrementAndGet();
        var taken = new AtomicBoolean();
        waiting.put(id, new Waiting(registration, document, context, taken));
        try {
            async.run().name("hooks").within(HOOK_LIMIT).background(() -> {
                waiting.remove(id);
                // Handed to a background job at shutdown: that job runs it instead.
                if (taken.compareAndSet(false, true)) runRegistration(registration, document, context, cause);
            });
        } catch (BaobabAsyncException busy) {
            waiting.remove(id);
            moveOrRun(registration, document, context, cause);
        }
    }

    /** The server is full. Never lose a hook: it waits as a background job when it can, or runs here. */
    private void moveOrRun(HookRegistration registration, BaobabDocument document, HookContext context, Observation cause) {
        AsyncHookReplay later = replay == null ? null : replay.getIfAvailable();
        if (later != null && later.canMove(registration, document)) {
            try {
                later.move(registration, document, context);
                async.notice("hooks", "moved to background jobs");
                return;
            } catch (RuntimeException notQueued) {
                log.warn("Async hook {} could not wait as a job, so it runs now: {}", registration.description(), notQueued.getMessage());
            }
        }
        async.notice("hooks", "ran on the saving request's thread");
        runRegistration(registration, document, context, cause);
    }

    /** When the server stops, hooks still waiting in memory become background jobs, so a restart loses none it can keep. */
    @PreDestroy
    void handOver() {
        AsyncHookReplay later = replay == null ? null : replay.getIfAvailable();
        int moved = 0, lost = 0;
        RuntimeException firstCause = null;
        for (var entry : List.copyOf(waiting.entrySet())) {
            Waiting hook = entry.getValue();
            if (!hook.taken().compareAndSet(false, true)) continue;
            waiting.remove(entry.getKey());
            try {
                if (later != null && later.canMove(hook.registration(), hook.document())) {
                    // The stopping thread has no workspace of its own: the job is written in the hook's workspace.
                    TenantContext.runAs(TenantContext.system(hook.context().tenantId()),
                            () -> later.move(hook.registration(), hook.document(), hook.context()));
                    moved++;
                } else {
                    lost++;
                }
            } catch (RuntimeException notQueued) {
                if (firstCause == null) firstCause = notQueued;
                lost++;
            }
        }
        if (moved + lost > 0) log.warn("Server stopping: {} waiting hooks became background jobs, {} could not and will not run.", moved, lost);
        if (firstCause != null) log.warn("The first waiting hook that could not become a background job failed with: {}", firstCause.getMessage(), firstCause);
    }

    /** Runs a hook that waited as a background job. */
    /** Runs the hook here and now; returns its failure, already logged, or null. */
    Exception runNow(HookRegistration registration, BaobabDocument document, HookContext context) {
        return runRegistration(registration, document, context, null);
    }

    @Autowired(required = false)
    void setReplay(ObjectProvider<AsyncHookReplay> replay) {
        this.replay = replay;
    }

    private Exception runRegistration(HookRegistration registration, BaobabDocument document, HookContext context, Observation cause) {
        Exception[] failed = {null};
        TenantExecution execution = new TenantExecution(
                context.tenantId(),
                context.userId(),
                context.roles(),
                context.systemMode());
        long startedAt = System.nanoTime();
        Observation observation = Observation.createNotStarted(BaobabConstants.Metrics.HOOK_OBSERVATION, observations)
                .parentObservation(cause)
                .contextualName("hook " + registration.resource() + " " + registration.event())
                .lowCardinalityKeyValue("resource", String.valueOf(registration.resource()))
                .lowCardinalityKeyValue("event", String.valueOf(registration.event()))
                .highCardinalityKeyValue("hook", String.valueOf(registration.description())).start();
        TenantContext.runAs(execution, () -> {
            try (Observation.Scope scope = observation.openScope()) {
                registration.handler().run(document, context);
            } catch (Exception exception) {
                observation.error(exception);
                if (metrics != null) {
                    metrics.incrementCounter(BaobabConstants.Metrics.HOOK_FAILURE, registration.metricTags());
                }
                log.warn(
                        "Async hook [{}] failed for {}/{}: {}",
                        registration.description(),
                        registration.resource(),
                        registration.event(),
                        exception.getMessage(),
                        exception);
                recordFailure(registration, document, exception);
                failed[0] = exception;
            } finally {
                observation.stop();
                if (metrics != null) {
                    metrics.recordTimer(
                            BaobabConstants.Metrics.HOOK_EXECUTION,
                            Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                            registration.metricTags());
                }
            }
        });
        return failed[0];
    }

    // Nothing else reports an async failure; a failing hook on ExceptionLog itself is not logged again.
    private void recordFailure(HookRegistration registration, BaobabDocument document, Exception exception) {
        BaobabExceptionLogger logger = exceptionLogger == null ? null : exceptionLogger.getIfAvailable();
        if (logger == null || BaobabConstants.Resources.EXCEPTION_LOG.equals(registration.resource())) {
            return;
        }
        try {
            logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Async hook failed: " + registration.description())
                    .source("hook")
                    .referenceType(registration.resource())
                    .referenceId(document == null ? null : document.getId())
                    .throwable(exception)
                    .build());
        } catch (Exception loggingFailure) {
            log.warn("Failed to queue ExceptionLog entry for async hook: {}", loggingFailure.getMessage());
        }
    }
}

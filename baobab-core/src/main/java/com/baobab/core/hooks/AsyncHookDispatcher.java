package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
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
    static final java.time.Duration HOOK_LIMIT = java.time.Duration.ofMinutes(10);

    /** Runs hooks through {@code Baobab.async()} on the server; tests hand an executor instead. */
    private final com.baobab.core.async.BaobabAsync async;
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
    public AsyncHookDispatcher(com.baobab.core.async.BaobabAsync async, BaobabMetrics metrics,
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
        try {
            async.run().name("hooks").within(HOOK_LIMIT).background(() -> runRegistration(registration, document, context, cause));
        } catch (com.baobab.core.exception.BaobabAsyncException busy) {
            // The server is full. Never lose a hook: it waits as a background job when it can, or runs here.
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
    }

    /** Runs a hook that waited as a background job. */
    void runNow(HookRegistration registration, BaobabDocument document, HookContext context) {
        runRegistration(registration, document, context, null);
    }

    @Autowired(required = false)
    void setReplay(ObjectProvider<AsyncHookReplay> replay) {
        this.replay = replay;
    }

    private void runRegistration(HookRegistration registration, BaobabDocument document, HookContext context, Observation cause) {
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
            } finally {
                observation.stop();
                if (metrics != null) {
                    metrics.recordTimer(
                            BaobabConstants.Metrics.HOOK_EXECUTION,
                            java.time.Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                            registration.metricTags());
                }
            }
        });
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

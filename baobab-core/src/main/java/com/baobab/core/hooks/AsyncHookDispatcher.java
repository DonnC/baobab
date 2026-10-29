package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.Executor;

@Component
@Slf4j
public class AsyncHookDispatcher {

    private final Executor executor;
    private final BaobabMetrics metrics;
    // Looked up lazily: the logger's own document service depends on the hook machinery.
    private final ObjectProvider<BaobabExceptionLogger> exceptionLogger;

    public AsyncHookDispatcher(@Qualifier("baobabTaskExecutor") Executor executor) {
        this(executor, null, null);
    }

    public AsyncHookDispatcher(@Qualifier("baobabTaskExecutor") Executor executor, BaobabMetrics metrics) {
        this(executor, metrics, null);
    }

    @Autowired
    public AsyncHookDispatcher(
            @Qualifier("baobabTaskExecutor") Executor executor,
            BaobabMetrics metrics,
            ObjectProvider<BaobabExceptionLogger> exceptionLogger) {
        this.executor = executor;
        this.metrics = metrics;
        this.exceptionLogger = exceptionLogger;
    }

    public void dispatch(List<HookRegistration> registrations, BaobabDocument document, HookContext context) {
        if (registrations == null || registrations.isEmpty()) {
            return;
        }

        for (HookRegistration registration : registrations) {
            CommittedEffects.run(() -> executor.execute(() -> runRegistration(registration, document, context)));
        }
    }

    private void runRegistration(HookRegistration registration, BaobabDocument document, HookContext context) {
        TenantExecution previous = TenantContext.current().orElse(null);
        TenantExecution execution = new TenantExecution(
                context.tenantId(),
                context.userId(),
                context.roles(),
                context.systemMode());
        long startedAt = System.nanoTime();

        try {
            TenantContext.setCurrent(execution);
            registration.handler().run(document, context);
        } catch (Exception exception) {
            if (metrics != null) {
                metrics.incrementCounter(
                        BaobabConstants.Metrics.HOOK_FAILURE,
                        java.util.Map.of(
                                "resource", registration.resource(),
                                "event", registration.event().name(),
                                "mode", registration.executionMode().name()));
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
            if (metrics != null) {
                metrics.recordTimer(
                        BaobabConstants.Metrics.HOOK_EXECUTION,
                        java.time.Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                        java.util.Map.of(
                                "resource", registration.resource(),
                                "event", registration.event().name(),
                                "mode", registration.executionMode().name()));
            }
            if (previous == null) {
                TenantContext.clear();
            } else {
                TenantContext.setCurrent(previous);
            }
        }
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
                    .referenceDoctype(registration.resource())
                    .referenceId(document == null ? null : document.getId())
                    .throwable(exception)
                    .build());
        } catch (Exception loggingFailure) {
            log.warn("Failed to queue ExceptionLog entry for async hook: {}", loggingFailure.getMessage());
        }
    }
}

package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.CommittedEffects;
import lombok.extern.slf4j.Slf4j;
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

    public AsyncHookDispatcher(@Qualifier("baobabTaskExecutor") Executor executor) {
        this(executor, null);
    }

    @Autowired
    public AsyncHookDispatcher(@Qualifier("baobabTaskExecutor") Executor executor, BaobabMetrics metrics) {
        this.executor = executor;
        this.metrics = metrics;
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
}

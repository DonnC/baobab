package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.Executor;

@Component
@Slf4j
public class AsyncHookDispatcher {

    private final Executor executor;

    public AsyncHookDispatcher(@Qualifier("baobabTaskExecutor") Executor executor) {
        this.executor = executor;
    }

    public void dispatch(List<HookRegistration> registrations, BaobabDocument document, HookContext context) {
        if (registrations == null || registrations.isEmpty()) {
            return;
        }

        for (HookRegistration registration : registrations) {
            executor.execute(() -> runRegistration(registration, document, context));
        }
    }

    private void runRegistration(HookRegistration registration, BaobabDocument document, HookContext context) {
        TenantExecution execution = new TenantExecution(
                context.tenantId(),
                context.userId(),
                context.roles(),
                context.systemMode());

        try {
            TenantContext.setCurrent(execution);
            registration.handler().run(document, context);
        } catch (Exception exception) {
            log.warn(
                    "Async hook [{}] failed for {}/{}: {}",
                    registration.description(),
                    registration.resource(),
                    registration.event(),
                    exception.getMessage(),
                    exception);
        } finally {
            TenantContext.clear();
        }
    }
}

package com.baobab.core.service;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Slf4j
public class BaobabExceptionLogEventListener {

    private final BaobabExceptionLogger exceptionLogger;

    public BaobabExceptionLogEventListener(BaobabExceptionLogger exceptionLogger) {
        this.exceptionLogger = exceptionLogger;
    }

    @Async("baobabTaskExecutor")
    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onExceptionLogRequested(BaobabExceptionLogger.ExceptionLogRequestedEvent event) {
        TenantExecution previous = TenantContext.current().orElse(null);
        try {
            if (event.execution() != null) {
                TenantContext.setCurrent(event.execution());
            }
            exceptionLogger.log(event.command());
        } catch (Exception exception) {
            log.warn(
                    "Failed to persist ExceptionLog entry asynchronously for title={} source={}",
                    event.command().title(),
                    event.command().source(),
                    exception);
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }
}

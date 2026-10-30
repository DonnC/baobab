package com.baobab.core.service;

import com.baobab.core.security.TenantContext;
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
        try {
            if (event.execution() == null) {
                exceptionLogger.log(event.command());
            } else {
                TenantContext.runAs(event.execution(), () -> exceptionLogger.log(event.command()));
            }
        } catch (Exception exception) {
            log.warn(
                    "Failed to persist ExceptionLog entry asynchronously for title={} source={}",
                    event.command().title(),
                    event.command().source(),
                    exception);
        }
    }
}

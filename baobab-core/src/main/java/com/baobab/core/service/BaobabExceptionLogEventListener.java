package com.baobab.core.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class BaobabExceptionLogEventListener {

    private final BaobabExceptionLogger exceptionLogger;

    public BaobabExceptionLogEventListener(BaobabExceptionLogger exceptionLogger) {
        this.exceptionLogger = exceptionLogger;
    }

    @Async("baobabTaskExecutor")
    @EventListener
    public void onExceptionLogRequested(BaobabExceptionLogger.ExceptionLogRequestedEvent event) {
        try {
            exceptionLogger.log(event.command());
        } catch (Exception exception) {
            log.warn("Failed to persist ExceptionLog entry asynchronously: {}", exception.getMessage());
        }
    }
}

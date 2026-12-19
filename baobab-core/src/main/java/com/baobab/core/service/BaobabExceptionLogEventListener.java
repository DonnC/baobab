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
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.baobab.core.metrics.BaobabMetrics metrics;
    private final java.util.concurrent.atomic.AtomicLong lastFailureLog = new java.util.concurrent.atomic.AtomicLong();

    public BaobabExceptionLogEventListener(BaobabExceptionLogger exceptionLogger) {
        this.exceptionLogger = exceptionLogger;
    }

    @Async("baobabExceptionExecutor")
    @EventListener
    public void onExceptionLogRequested(BaobabExceptionLogger.ExceptionLogRequestedEvent event) {
        try {
            if (event.execution() == null) {
                exceptionLogger.logSync(event.command());
            } else {
                TenantContext.runAs(event.execution(), () -> exceptionLogger.logSync(event.command()));
            }
        } catch (Exception exception) {
            if(metrics!=null) metrics.incrementCounter(com.baobab.core.utils.BaobabConstants.Metrics.EXCEPTION_LOG_CAPTURE_FAILURE,java.util.Map.of("reason","storage"));
            long now=System.currentTimeMillis(),previous=lastFailureLog.get();
            if(now-previous>=60000 && lastFailureLog.compareAndSet(previous,now))
                log.error("Exception log persistence unavailable; failureType={}",exception.getClass().getSimpleName());
        }
    }
}

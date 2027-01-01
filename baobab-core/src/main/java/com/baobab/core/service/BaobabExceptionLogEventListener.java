package com.baobab.core.service;

import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Slf4j
public class BaobabExceptionLogEventListener {

    private final BaobabExceptionLogger exceptionLogger;
    @Autowired(required=false)
    private BaobabMetrics metrics;
    private final AtomicLong lastFailureLog = new AtomicLong();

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
            if(metrics!=null) metrics.incrementCounter(BaobabConstants.Metrics.EXCEPTION_LOG_CAPTURE_FAILURE,Map.of("reason","storage"));
            long now=System.currentTimeMillis(),previous=lastFailureLog.get();
            if(now-previous>=60000 && lastFailureLog.compareAndSet(previous,now))
                log.error("Exception log persistence unavailable; failureType={}",exception.getClass().getSimpleName());
        }
    }
}

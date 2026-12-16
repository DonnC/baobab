package com.baobab.server.audit;

import com.baobab.core.context.BaobabExecution;
import com.baobab.core.audit.*;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.*;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/** Bounded, in-memory HTTP evidence. Document evidence retains its caller's transaction. */
@Component
@Slf4j
public class AuditRequestWriter {
    private final AuditRecorder recorder;
    private final BaobabMetrics metrics;
    private final java.util.concurrent.atomic.AtomicLong lastFailureLog = new java.util.concurrent.atomic.AtomicLong();
    public AuditRequestWriter(AuditRecorder recorder,BaobabMetrics metrics) {this.recorder=recorder;this.metrics=metrics;}

    public void submit(AuditExecutionContext.State snapshot,AuditEventRequest event) {
        try {
            BaobabExecution.current().withAudit(snapshot)
                    .withTenant(new TenantExecution(snapshot.tenant==null?AuditRequestFilter.INSTALLATION_SCOPE:snapshot.tenant,
                            snapshot.actor==null?"anonymous":snapshot.actor,Set.of(),false))
                    .run(()->recorder.record(event));
        } catch(RuntimeException failure) {failed(snapshot.requestId,"preparation",failure);}
    }

    private void failed(String requestId,String reason,RuntimeException failure) {
        metrics.incrementCounter(BaobabConstants.Metrics.AUDIT_CAPTURE_FAILURE,Map.of("source","http","reason",reason));
        long now=System.currentTimeMillis(),previous=lastFailureLog.get();
        if(now-previous>=60000 && lastFailureLog.compareAndSet(previous,now))
            log.error("Audit request preparation failed; requestId={} reason={} failureType={}",requestId,reason,failure.getClass().getSimpleName());
    }
}

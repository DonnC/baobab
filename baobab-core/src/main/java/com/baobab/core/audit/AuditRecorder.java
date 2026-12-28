package com.baobab.core.audit;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.SaveOptions;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;
import static com.baobab.core.audit.AuditFields.*;

/** Async append by default, with an explicit transactional writer for trusted callers. */
@Service
@Slf4j
public class AuditRecorder {
    private final BaobabDB db;
    private final BResourceRegistry registry;
    private final BaobabJsonUtils json;
    private final java.util.concurrent.Executor executor;
    private final com.baobab.core.metrics.BaobabMetrics metrics;
    private final org.springframework.transaction.support.TransactionTemplate independent, joined;
    private final java.util.concurrent.atomic.AtomicLong lastFailureLog = new java.util.concurrent.atomic.AtomicLong();

    public AuditRecorder(BaobabDB db, BResourceRegistry registry, BaobabJsonUtils json,
            @org.springframework.beans.factory.annotation.Qualifier("baobabAuditExecutor") java.util.concurrent.Executor executor,
            com.baobab.core.metrics.BaobabMetrics metrics, org.springframework.transaction.PlatformTransactionManager transactions) {
        this.db=db;this.registry=registry;this.json=json;this.executor=executor;this.metrics=metrics;
        joined=new org.springframework.transaction.support.TransactionTemplate(transactions);
        independent=new org.springframework.transaction.support.TransactionTemplate(transactions);
        independent.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    private static final String PROCESS_INSTANCE = UUID.randomUUID().toString();
    @org.springframework.beans.factory.annotation.Value("${baobab.audit.instance:}")
    private String configuredInstance = "";
    /** A default per-JVM identity; operators may assign a stable deployment instance label. */
    public String instanceId() {return configuredInstance.isBlank()?PROCESS_INSTANCE:bound(configuredInstance);}

    /** Default fire-and-forget append. Returned ID identifies the submission, not a delivery receipt. */
    public String record(String action, String type, String id) {
        return record(AuditEventRequest.builder().action(action).referenceType(type).referenceId(id).build());
    }

    /** Whether automatic and submitted events are saved in the caller's transaction, at the cost of its time. */
    @org.springframework.beans.factory.annotation.Value("${baobab.audit.with-transaction:false}")
    private boolean withTransaction;

    public String record(AuditEventRequest request) {
        if(withTransaction) return joined.execute(status->insert(prepare(request)));
        var entry=prepare(request);
        var execution=TenantContext.requireCurrent();
        Runnable submit=()-> {
            try {
                executor.execute(()-> {
                    try {
                        TenantContext.runAs(execution,()->independent.executeWithoutResult(status->insert(entry)));
                    } catch (RuntimeException failure) { failed("storage",failure); }
                });
            } catch (RuntimeException failure) { failed("queue",failure); }
        };
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                && org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() {submit.run();}
                });
        } else submit.run();
        return entry.getName();
    }

    /** Explicit atomic evidence: joins the caller transaction and propagates append failures. */
    @Transactional
    public String recordSync(String action,String type,String id) {
        return insert(prepare(AuditEventRequest.builder().action(action).referenceType(type).referenceId(id).build()));
    }

    @Transactional
    public String recordSync(AuditEventRequest request) {return insert(prepare(request));}

    private GenericDocument prepare(AuditEventRequest request) {
        if(request == null || request.action() == null || !request.action().matches("[a-zA-Z][a-zA-Z0-9_.:-]{0,139}"))
            throw new BaobabValidationException("Audit action must be a bounded namespaced identifier");
        TenantExecution execution=TenantContext.current().orElseThrow(() -> new BaobabValidationException("Audit events require an explicit tenant execution"));
        var context=AuditExecutionContext.current().orElse(null);
        var entry=new GenericDocument();
        entry.setResourceType(BaobabConstants.Resources.AUDIT_EVENT);
        entry.setId(UUID.randomUUID());entry.setName(entry.getId().toString());entry.setTenantId(execution.tenantId());
        var now=Instant.now();entry.setCreatedAt(now);entry.setModifiedAt(now);entry.setVersion(0L);entry.setDocstatus(0);
        entry.setCreatedBy(execution.userId());entry.setModifiedBy(execution.userId());entry.setOwner(execution.userId());
        var values=entry.getData();
        values.put(INSTANCE,instanceId());values.put(OCCURRED_AT,request.occurredAt()==null?now:request.occurredAt());values.put(SCHEMA_VERSION,1);
        values.put(ACTION,request.action());values.put(CATEGORY,(request.category()==null?AuditCategory.APPLICATION:request.category()).name());
        values.put(OUTCOME,(request.outcome()==null?AuditOutcome.COMPLETED:request.outcome()).name());
        values.put(ACTOR,bound(execution.userId()));values.put(ACTOR_KIND,(execution.systemMode()?AuditActorKind.SYSTEM:AuditActorKind.USER).name());
        values.put(REFERENCE_TYPE,bound(request.referenceType()!=null?request.referenceType():context==null?null:context.referenceType));
        values.put(REFERENCE_ID,bound(request.referenceId()!=null?request.referenceId():context==null?null:context.referenceId));
        values.put(REFERENCE_NAME,bound(request.referenceName()!=null?request.referenceName():context==null?null:context.referenceName));values.put(SOURCE,bound(request.source()));
        values.put(OPERATION_ID,bound(request.operationId()!=null?request.operationId():context==null?null:context.operationId));values.put(REASON_CODE,bound(request.reasonCode()));
        values.put(LABEL,bound(request.label()));
        if(context!=null) {
            values.put(SESSION,context.session);
            if(context.connectedApp!=null) values.put(CONNECTED_APP,bound(context.connectedApp));
            values.put(REQUEST_ID,context.requestId);values.put(EXTERNAL_REQUEST_ID,context.externalId);
            values.put(HTTP_METHOD,context.method);values.put(REQUEST_PATH,context.path);
            values.put(CLIENT_IP,context.ip);values.put(USER_AGENT,context.userAgent);
            if(context.actorKind!=null && java.util.Objects.equals(context.actor,execution.userId()) && java.util.Objects.equals(context.tenant,execution.tenantId()))
                values.put(ACTOR_KIND,context.actorKind.name());
            if(context.initiator!=null) values.put(INITIATOR,bound(context.initiator));
            else if(context.actor!=null && !java.util.Objects.equals(context.actor,execution.userId())) values.put(INITIATOR,bound(context.actor));
        }
        if(request.initiator()!=null) values.put(INITIATOR,bound(request.initiator()));
        if("anonymous".equals(execution.userId())) values.put(ACTOR_KIND,AuditActorKind.ANONYMOUS.name());
        if(request.httpStatus()!=null) values.put(HTTP_STATUS,request.httpStatus());
        if(request.requestPath()!=null) values.put(REQUEST_PATH,AuditExecutionContext.bounded(request.requestPath(),1024));
        if(request.details()!=null) {
            var bounded=json.read(json.writeBounded(request.details(),DETAILS_MAX_BYTES),java.util.Map.class);
            values.put(DETAILS,json.writeBounded(BaobabSecretUtils.mask(bounded),DETAILS_MAX_BYTES));
        }
        return entry;
    }

    private String insert(GenericDocument entry) {
        try {
            db.save(registry.getRequired(BaobabConstants.Resources.AUDIT_EVENT),entry,SaveOptions.appendOnlyInsert());
        } catch(org.springframework.dao.DataAccessException failure) {
            throw new com.baobab.core.exception.BaobabPersistenceException("Could not append audit event",failure);
        }
        return entry.getName();
    }
    private void failed(String reason,RuntimeException failure) {
        metrics.incrementCounter(BaobabConstants.Metrics.AUDIT_CAPTURE_FAILURE,java.util.Map.of("source","ledger","reason",reason));
        long now=System.currentTimeMillis(), previous=lastFailureLog.get();
        if (now-previous>=60000 && lastFailureLog.compareAndSet(previous,now))
            log.error("Audit async capture unavailable; reason={} failureType={}; see audit failure metrics",reason,failure.getClass().getSimpleName());
    }
    private String bound(String value) {
        if(value!=null && value.length()>140) throw new BaobabValidationException("Audit identifiers must not exceed 140 characters");
        return value;
    }
}

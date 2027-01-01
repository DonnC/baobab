package com.baobab.core.audit;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.SaveOptions;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.stream.BaobabOnStream;
import com.baobab.core.stream.BaobabStreams;
import com.baobab.core.stream.StreamEvent;
import com.baobab.core.utils.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.baobab.core.audit.AuditFields.*;

/** Async append by default, with an explicit transactional writer for trusted callers. */
@Service
@Slf4j
public class AuditRecorder {
    private final BaobabDB db;
    private final BResourceRegistry registry;
    private final BaobabJsonUtils json;
    private final Executor executor;
    private final BaobabMetrics metrics;
    private final TransactionTemplate independent, joined;
    private final AtomicLong lastFailureLog = new AtomicLong();

    public AuditRecorder(BaobabDB db, BResourceRegistry registry, BaobabJsonUtils json,
            @Qualifier("baobabAuditExecutor") Executor executor,
            BaobabMetrics metrics, PlatformTransactionManager transactions) {
        this.db=db;this.registry=registry;this.json=json;this.executor=executor;this.metrics=metrics;
        joined=new TransactionTemplate(transactions);
        independent=new TransactionTemplate(transactions);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    private static final String PROCESS_INSTANCE = UUID.randomUUID().toString();
    @Value("${baobab.audit.instance:}")
    private String configuredInstance = "";
    /** A default per-JVM identity; operators may assign a stable deployment instance label. */
    public String instanceId() {return configuredInstance.isBlank()?PROCESS_INSTANCE:bound(configuredInstance);}

    /** Stream that carries audit events from the request to whichever server writes them, when Redis is on. */
    public static final String STREAM = "baobab.audit";
    /**
     * Newest events the stream keeps, about: up to some 100 MB of Redis at 1 KB each. Written events stay until newer
     * ones push them out; only if the writers fell this far behind would unwritten ones be lost.
     */
    static final long STREAM_KEEP = 100_000;
    private BaobabStreams streams;
    private BaobabSharedStore shared;

    @Autowired(required = false)
    void streams(BaobabStreams streams, BaobabSharedStore shared) {
        this.streams = streams;
        this.shared = shared;
    }

    /**
     * Default fire-and-forget append. Returned ID identifies the submission, not a delivery receipt. With Redis, the
     * event goes on the {@link #STREAM} stream once the caller commits: it survives this server stopping and any server
     * writes it. Without Redis, or when Redis cannot take it, a bounded queue on this server writes it.
     */
    public String record(String action, String type, String id) {
        return record(AuditEventRequest.builder().action(action).referenceType(type).referenceId(id).build());
    }

    /** Whether automatic and submitted events are saved in the caller's transaction, at the cost of its time. */
    @Value("${baobab.audit.with-transaction:false}")
    private boolean withTransaction;

    public String record(AuditEventRequest request) {
        if(withTransaction) return joined.execute(status->insert(prepare(request)));
        var entry=prepare(request);
        var execution=TenantContext.requireCurrent();
        Runnable submit=()-> {
            if (streamed(execution, entry)) return;
            try {
                executor.execute(()-> {
                    try {
                        TenantContext.runAs(execution,()->independent.executeWithoutResult(status->insert(entry)));
                    } catch (RuntimeException failure) { failed("storage",failure); }
                });
            } catch (RuntimeException failure) { failed("queue",failure); }
        };
        if(TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override public void afterCommit() {submit.run();}
                });
        } else submit.run();
        return entry.getName();
    }

    private boolean streamed(TenantExecution execution, GenericDocument entry) {
        if (streams == null || shared == null || !shared.sharedBetweenServers()) return false;
        try {
            Map<String, Object> values = new LinkedHashMap<>(entry.getData());
            if (values.get(OCCURRED_AT) instanceof Instant at) values.put(OCCURRED_AT, at.toEpochMilli());
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("id", entry.getId().toString());
            event.put("by", entry.getCreatedBy());
            event.put("at", entry.getCreatedAt().toEpochMilli());
            event.put("values", values);
            TenantContext.runAs(execution, () -> streams.named(STREAM).keepingAbout(STREAM_KEEP).add(event));
            return true;
        } catch (RuntimeException unavailable) {
            failed("stream", unavailable);
            return false;   // this server's queue writes it instead
        }
    }

    /** Writes an audit event taken from the stream, on whichever server took it. Written once, however often it is read. */
    @BaobabOnStream(stream = STREAM, group = "audit-writer")
    public void writeFromStream(StreamEvent event) {
        Map<String, Object> data = event.data();
        if (!(data.get("values") instanceof Map<?, ?> values) || data.get("id") == null || event.workspace() == null) return;
        var entry = new GenericDocument();
        entry.setResourceType(BaobabConstants.Resources.AUDIT_EVENT);
        entry.setId(UUID.fromString(String.valueOf(data.get("id"))));
        entry.setName(entry.getId().toString());
        entry.setTenantId(event.workspace());
        Instant at = data.get("at") instanceof Number millis ? Instant.ofEpochMilli(millis.longValue()) : event.at();
        entry.setCreatedAt(at);
        entry.setModifiedAt(at);
        entry.setVersion(0L);
        entry.setDocstatus(0);
        String by = data.get("by") == null ? null : String.valueOf(data.get("by"));
        entry.setCreatedBy(by);
        entry.setModifiedBy(by);
        entry.setOwner(by);
        values.forEach((key, value) -> entry.getData().put(String.valueOf(key), value));
        if (entry.getData().get(OCCURRED_AT) instanceof Number millis) entry.getData().put(OCCURRED_AT, Instant.ofEpochMilli(millis.longValue()));
        for (String whole : List.of(SCHEMA_VERSION, HTTP_STATUS)) {
            if (entry.getData().get(whole) instanceof Number number) entry.getData().put(whole, number.intValue());
        }
        try {
            independent.executeWithoutResult(status -> insert(entry));
        } catch (BaobabPersistenceException failure) {
            if (failure.getCause() instanceof DuplicateKeyException) return;   // already written
            throw failure;   // tried again in a minute, on any server
        }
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
            if(context.actorKind!=null && Objects.equals(context.actor,execution.userId()) && Objects.equals(context.tenant,execution.tenantId()))
                values.put(ACTOR_KIND,context.actorKind.name());
            if(context.initiator!=null) values.put(INITIATOR,bound(context.initiator));
            else if(context.actor!=null && !Objects.equals(context.actor,execution.userId())) values.put(INITIATOR,bound(context.actor));
        }
        if(request.initiator()!=null) values.put(INITIATOR,bound(request.initiator()));
        if("anonymous".equals(execution.userId())) values.put(ACTOR_KIND,AuditActorKind.ANONYMOUS.name());
        if(request.httpStatus()!=null) values.put(HTTP_STATUS,request.httpStatus());
        if(request.requestPath()!=null) values.put(REQUEST_PATH,AuditExecutionContext.bounded(request.requestPath(),1024));
        if(request.details()!=null) {
            var bounded=json.read(json.writeBounded(request.details(),DETAILS_MAX_BYTES),Map.class);
            values.put(DETAILS,json.writeBounded(BaobabSecretUtils.mask(bounded),DETAILS_MAX_BYTES));
        }
        return entry;
    }

    private String insert(GenericDocument entry) {
        try {
            db.save(registry.getRequired(BaobabConstants.Resources.AUDIT_EVENT),entry,SaveOptions.appendOnlyInsert());
        } catch(DataAccessException failure) {
            throw new BaobabPersistenceException("Could not append audit event",failure);
        }
        return entry.getName();
    }
    private void failed(String reason,RuntimeException failure) {
        metrics.incrementCounter(BaobabConstants.Metrics.AUDIT_CAPTURE_FAILURE,Map.of("source","ledger","reason",reason));
        long now=System.currentTimeMillis(), previous=lastFailureLog.get();
        if (now-previous>=60000 && lastFailureLog.compareAndSet(previous,now))
            log.error("Audit async capture unavailable; reason={} failureType={}; see audit failure metrics",reason,failure.getClass().getSimpleName());
    }
    private String bound(String value) {
        if(value!=null && value.length()>140) throw new BaobabValidationException("Audit identifiers must not exceed 140 characters");
        return value;
    }
}

package com.baobab.core.audit;

import com.baobab.core.context.BaobabExecution;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import java.util.Map;
import java.util.Optional;

/** Correlation for one request or job, independent of diagnostic logging and bound for as long as the work runs. */
public final class AuditExecutionContext {
    private AuditExecutionContext() {}
    public static Optional<State> current() { return Optional.ofNullable(BaobabExecution.current().audit()); }
    public static State requireCurrent() {
        return current().orElseThrow(()->new BaobabConfigurationException("No audit execution context is active"));
    }
    /** A new context; run the work with {@code BaobabExecution.current().withAudit(state)}. */
    public static State create(String externalId, String method, String path, String ip, String userAgent) {
        return new State(BaobabReference.next(), bounded(externalId,140), method,
                bounded(path,1024), bounded(ip,140), bounded(userAgent,512));
    }
    /** A new context for one run of a background job. */
    public static State job() {return new State(BaobabReference.next(),null,null,null,null,null);}
    /** Detached copy for bounded async work; never retain a servlet request or mutable thread context. */
    public static State snapshot() {
        State state = requireCurrent();
        State copy = new State(state.requestId,state.externalId,state.method,state.path,state.ip,state.userAgent);
        copy.tenant=state.tenant; copy.actor=state.actor; copy.actorKind=state.actorKind;
        copy.action=state.action; copy.category=state.category; copy.outcome=state.outcome;
        copy.errorCode=state.errorCode; copy.issue=state.issue; copy.session=state.session;
        copy.operationId=state.operationId; copy.initiator=state.initiator; copy.connectedApp=state.connectedApp;
        copy.details=state.details;
        copy.referenceType=state.referenceType; copy.referenceId=state.referenceId; copy.referenceName=state.referenceName;
        return copy;
    }
    public static void identity(String tenant, String actor, AuditActorKind kind) {
        current().ifPresent(state -> {state.tenant = tenant; state.actor = actor; state.actorKind = kind;});
    }
    public static void target(String type, BaobabDocument document) {
        target(type,document.getId().toString(),document.getName());
    }
    public static void target(String type,String id,String name) {
        current().ifPresent(state -> {state.referenceType=type;state.referenceId=id;state.referenceName=name;});
    }
    public static void action(String action, AuditCategory category) {
        current().ifPresent(state -> {state.action=action;state.category=category;});
    }
    /** Facts kept with the event of this request. Never put secrets or whole records in it. */
    public static void details(Map<String,Object> details) {
        current().ifPresent(state -> state.details=details==null?Map.of():Map.copyOf(details));
    }
    public static String bounded(String value, int limit) {
        if (value == null) return null;
        return value.substring(0,Math.min(value.length(),limit)).replaceAll("[\\p{Cntrl}]", "");
    }
    public static final class State {
        public final String requestId, externalId, method, path, ip, userAgent;
        /** How the work failed: its error code, and the {@link BaobabReference#issue} of what was logged. */
        public String errorCode, issue;
        /** The Connected App the call came through, as "Name (client id) · grant"; null for other callers. */
        public String connectedApp;
        /** Which sign-in the work belongs to; not the session id, which would let a reader use it. */
        public String session;
        public String tenant, actor, action, operationId, initiator, referenceType, referenceId, referenceName;
        public Map<String,Object> details = Map.of();
        public AuditActorKind actorKind;
        public AuditCategory category;
        public AuditOutcome outcome;
        private State(String requestId,String externalId,String method,String path,String ip,String userAgent) {
            this.requestId=requestId;this.externalId=externalId;this.method=method;this.path=path;this.ip=ip;this.userAgent=userAgent;
        }
    }
}

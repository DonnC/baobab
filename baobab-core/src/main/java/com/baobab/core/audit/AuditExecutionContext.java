package com.baobab.core.audit;

import java.util.Optional;
import java.util.UUID;

/** Correlation lives independently of diagnostic logging; scopes restore thread-pool state. */
public final class AuditExecutionContext {
    private AuditExecutionContext() {}
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();
    public static Optional<State> current() { return Optional.ofNullable(CURRENT.get()); }
    public static State requireCurrent() {
        return current().orElseThrow(()->new com.baobab.core.exception.BaobabConfigurationException("No audit execution context is active"));
    }
    public static Scope open(String externalId, String method, String path, String ip, String userAgent) {
        State previous = CURRENT.get();
        CURRENT.set(new State(UUID.randomUUID().toString(), bounded(externalId,140), method,
                bounded(path,1024), bounded(ip,140), bounded(userAgent,512)));
        return () -> { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); };
    }
    /** Detached copy for bounded async work; never retain a servlet request or mutable thread context. */
    public static State snapshot() {
        State state = requireCurrent();
        State copy = new State(state.requestId,state.externalId,state.method,state.path,state.ip,state.userAgent);
        copy.tenant=state.tenant; copy.actor=state.actor; copy.actorKind=state.actorKind;
        copy.action=state.action; copy.category=state.category; copy.outcome=state.outcome;
        copy.operationId=state.operationId; copy.initiator=state.initiator;
        copy.referenceType=state.referenceType; copy.referenceId=state.referenceId; copy.referenceName=state.referenceName;
        return copy;
    }
    public static Scope restore(State snapshot) {
        State previous = CURRENT.get();
        CURRENT.set(snapshot);
        return () -> {if(previous == null) CURRENT.remove(); else CURRENT.set(previous);};
    }
    public static void identity(String tenant, String actor, AuditActorKind kind) {
        current().ifPresent(state -> {state.tenant = tenant; state.actor = actor; state.actorKind = kind;});
    }
    public static void target(String type, com.baobab.core.document.BaobabDocument document) {
        target(type,document.getId().toString(),document.getName());
    }
    public static void target(String type,String id,String name) {
        current().ifPresent(state -> {state.referenceType=type;state.referenceId=id;state.referenceName=name;});
    }
    public static void action(String action, AuditCategory category) {
        current().ifPresent(state -> {state.action=action;state.category=category;});
    }
    public static String bounded(String value, int limit) {
        if (value == null) return null;
        return value.substring(0,Math.min(value.length(),limit)).replaceAll("[\\p{Cntrl}]", "");
    }
    public interface Scope extends AutoCloseable { @Override void close(); }
    public static final class State {
        public final String requestId, externalId, method, path, ip, userAgent;
        public String tenant, actor, action, operationId, initiator, referenceType, referenceId, referenceName;
        public AuditActorKind actorKind;
        public AuditCategory category;
        public AuditOutcome outcome;
        private State(String requestId,String externalId,String method,String path,String ip,String userAgent) {
            this.requestId=requestId;this.externalId=externalId;this.method=method;this.path=path;this.ip=ip;this.userAgent=userAgent;
        }
    }
}

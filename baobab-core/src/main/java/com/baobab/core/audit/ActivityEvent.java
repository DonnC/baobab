package com.baobab.core.audit;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One thing that happened in an app, recorded when it calls {@link #record()} or {@link #recordNow()}:
 *
 * <pre>{@code
 * Baobab.activity().event("loan.approved").about(loan)
 *         .label("Approved by the branch manager").detail("amount", 12000).record();
 * }</pre>
 */
public final class ActivityEvent {
    private static final int LABEL_LENGTH = 200;

    private final AuditRecorder recorder;
    private final AuditEventRequest.AuditEventRequestBuilder request;
    private final Map<String, Object> details = new LinkedHashMap<>();

    ActivityEvent(AuditRecorder recorder, String action) {
        this.recorder = recorder;
        this.request = AuditEventRequest.builder().action(action).category(AuditCategory.APPLICATION);
        int dot = action == null ? -1 : action.indexOf('.');
        if (dot > 0) {
            request.source(action.substring(0, dot));
        }
    }

    /** The record it is about, so it shows in that record's timeline. */
    public ActivityEvent about(BaobabDocument document) {
        String type = document.getResourceType() != null ? document.getResourceType() : document.getClass().getSimpleName();
        if (document.getId() == null) {
            throw new BaobabValidationException("Save the " + type + " before recording activity about it");
        }
        request.referenceType(type).referenceId(document.getId().toString()).referenceName(document.getName());
        return this;
    }

    /** What people read in the timeline. Without it they see the action's name. */
    public ActivityEvent label(String label) {
        request.label(AuditExecutionContext.bounded(label, LABEL_LENGTH));
        return this;
    }

    /** Something worth keeping with it. Secrets are masked by name; do not put whole records here. */
    public ActivityEvent detail(String name, Object value) {
        details.put(name, value);
        return this;
    }

    /** It was refused: a limit, a rule, a missing approval. */
    public ActivityEvent denied(String reason) {
        return outcome(AuditOutcome.DENIED, reason);
    }

    /** It was tried and did not work. */
    public ActivityEvent failed(String reason) {
        return outcome(AuditOutcome.FAILED, reason);
    }

    private ActivityEvent outcome(AuditOutcome outcome, String reason) {
        request.outcome(outcome);
        return reason == null ? this : detail("reason", reason);
    }

    /** Steps that belong together across requests and jobs, such as one disbursement. */
    public ActivityEvent operation(String id) {
        request.operationId(id);
        return this;
    }

    /** Records it once the transaction commits, without keeping the caller waiting. */
    public void record() {
        recorder.record(build());
    }

    /** Records it in the caller's transaction: both are saved or neither. */
    public void recordNow() {
        recorder.recordSync(build());
    }

    private AuditEventRequest build() {
        return request.details(details.isEmpty() ? null : details).build();
    }
}

package com.baobab.core.exception;

import java.util.List;

/** Workflow failures share one exception with a stable reason, mapped to the {@code BB-7x} error codes. */
public class BaobabWorkflowException extends BaobabException {
    public enum Reason {
        /** The person may not take this action now: not among the approvers, already decided, or the maker. */
        NOT_ELIGIBLE,
        /** The action names a step or round that is no longer current: someone acted first. */
        STALE,
        /** The action does not exist in the record's current state. */
        UNKNOWN_ACTION,
        /** The action needs a reason. */
        REASON_REQUIRED,
        /** An app's check refused the action, with its message. */
        CHECK_FAILED,
        /** A business field changed while the request is in review. */
        FIELD_LOCKED,
        /** The record has no workflow. */
        NO_WORKFLOW,
        /** No route matched, an app rule failed, or a workflow file is invalid. */
        SETUP
    }

    private final Reason reason;
    private final List<String> problems;

    public BaobabWorkflowException(Reason reason, String message) {
        this(reason, message, List.of(), null);
    }

    public BaobabWorkflowException(Reason reason, String message, List<String> problems, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.problems = List.copyOf(problems);
    }

    public Reason getReason() { return reason; }

    /** Every problem a workflow file has, when publishing it failed. */
    public List<String> getProblems() { return problems; }

    @Override public ErrorCode code() {
        return switch (reason) {
            case NOT_ELIGIBLE, UNKNOWN_ACTION -> BaobabErrors.WORKFLOW_NOT_YOURS;
            case STALE -> BaobabErrors.WORKFLOW_MOVED;
            case REASON_REQUIRED, CHECK_FAILED -> BaobabErrors.WORKFLOW_REFUSED;
            case FIELD_LOCKED -> BaobabErrors.WORKFLOW_LOCKED;
            case NO_WORKFLOW -> BaobabErrors.NOT_FOUND;
            case SETUP -> BaobabErrors.WORKFLOW_SETUP;
        };
    }
    @Override public int getStatusCode() { return code().status(); }
    @Override public String getStatusReason() { return reason.name(); }
    @Override public String getErrorReason() { return reason.name(); }
}

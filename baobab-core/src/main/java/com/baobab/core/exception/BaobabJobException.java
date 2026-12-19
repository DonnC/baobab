package com.baobab.core.exception;

/** Execution failures share one exception family and a stable, inspectable reason. */
public class BaobabJobException extends BaobabException {
    public enum Reason { INVALID_HANDLER, INVALID_RESULT, INTERRUPTED, TIMEOUT, CORRUPT_STATE, EXECUTION_FAILED }
    private final Reason reason;
    public BaobabJobException(Reason reason, String message) { this(reason, message, null); }
    public BaobabJobException(Reason reason, String message, Throwable cause) { super(message, cause); this.reason = reason; }
    public Reason getReason() { return reason; }
    @Override public int getStatusCode() { return 500; }
    @Override public String getStatusReason() { return "Internal Server Error"; }
    @Override public ErrorCode code() {
        return switch (reason) {
            case TIMEOUT -> BaobabErrors.JOB_TIMED_OUT;
            case INVALID_HANDLER, INVALID_RESULT, INTERRUPTED, CORRUPT_STATE, EXECUTION_FAILED -> BaobabErrors.JOB_FAILED;
        };
    }
    @Override public String getErrorReason() { return reason.name(); }
}

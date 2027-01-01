package com.baobab.core.exception;

/** Work started through {@code Baobab.async()} that did not finish: it failed, took too long, or the server was full. */
public class BaobabAsyncException extends BaobabException {
    public enum Reason { FAILED, TIMED_OUT, BUSY, INTERRUPTED }

    private final Reason reason;
    private final String name;

    public BaobabAsyncException(Reason reason, String name, String message) {
        this(reason, name, message, null);
    }

    public BaobabAsyncException(Reason reason, String name, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.name = name;
    }

    public Reason getReason() { return reason; }

    /** The name the work was started with, such as {@code crm.push}. */
    public String getName() { return name; }

    @Override public int getStatusCode() { return code().status(); }

    @Override public String getStatusReason() {
        return switch (reason) {
            case TIMED_OUT -> "Gateway Timeout";
            case BUSY -> "Service Unavailable";
            case FAILED, INTERRUPTED -> "Internal Server Error";
        };
    }

    @Override public ErrorCode code() {
        return switch (reason) {
            case TIMED_OUT -> BaobabErrors.TOOK_TOO_LONG;
            case BUSY -> BaobabErrors.BUSY;
            case FAILED, INTERRUPTED -> BaobabErrors.UNEXPECTED;
        };
    }

    @Override public String getErrorReason() { return reason.name(); }
}

package com.baobab.core.exception;

/** Provider failures with stable reasons and no upstream credential details in public messages. */
public class BaobabAuthenticationException extends BaobabException {
    public enum Reason { UNSUPPORTED_OPERATION, INVALID_CREDENTIALS, UNAVAILABLE, IDENTITY_CONFLICT, INVALID_REQUEST }
    private final Reason reason;
    public BaobabAuthenticationException(Reason reason, String message) { this(reason, message, null); }
    public BaobabAuthenticationException(Reason reason, String message, Throwable cause) {
        super(message, cause); this.reason = reason;
    }
    public Reason getReason() { return reason; }
    @Override public int getStatusCode() {
        return switch (reason) {
            case UNSUPPORTED_OPERATION -> 501;
            case INVALID_CREDENTIALS -> 401;
            case UNAVAILABLE -> 503;
            case IDENTITY_CONFLICT -> 409;
            case INVALID_REQUEST -> 400;
        };
    }
    @Override public String getStatusReason() { return reason.name(); }
    @Override public String getErrorCode() { return "ERR-AUTH-" + reason.name(); }
}

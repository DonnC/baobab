package com.baobab.core.exception;

/** Provider failures with stable reasons and no upstream credential details in public messages. */
public class BaobabAuthenticationException extends BaobabException {
    public enum Reason { UNSUPPORTED_OPERATION, INVALID_CREDENTIALS, UNAVAILABLE, IDENTITY_CONFLICT, INVALID_REQUEST,
        /** The credentials were checked but the account may not sign in now (locked, disabled or password expired); the message says which. */
        ACCOUNT_BLOCKED }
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
            case ACCOUNT_BLOCKED -> 403;
        };
    }
    @Override public String getStatusReason() { return reason.name(); }
    @Override public ErrorCode code() {
        return switch (reason) {
            case INVALID_CREDENTIALS -> BaobabErrors.WRONG_SIGN_IN;
            case UNAVAILABLE -> BaobabErrors.SIGN_IN_DOWN;
            case UNSUPPORTED_OPERATION -> BaobabErrors.NOT_OFFERED;
            case IDENTITY_CONFLICT -> BaobabErrors.ALREADY_EXISTS;
            case INVALID_REQUEST -> BaobabErrors.INVALID;
            case ACCOUNT_BLOCKED -> BaobabErrors.ACCOUNT_BLOCKED;
        };
    }
    @Override public String getErrorReason() { return reason.name(); }
}

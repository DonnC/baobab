package com.baobab.core.exception;

/**
 * Assistant failures share one exception with a stable reason, so Desk and callers can tell a missing key from a
 * provider outage without parsing messages. Provider SDK errors are wrapped with their cause preserved.
 */
public class BaobabAiException extends BaobabException {
    public enum Reason {
        /** The assistant is off for the site or the workspace. */
        DISABLED(403),
        /** Settings are incomplete or invalid: no provider, model or key. */
        NOT_CONFIGURED(409),
        /** A user or workspace token limit was reached. */
        LIMIT_REACHED(429),
        /** The provider rejected the key. */
        PROVIDER_AUTHENTICATION(502),
        /** The provider is rate limiting this key. */
        PROVIDER_RATE_LIMITED(503),
        /** The provider failed or could not be reached. */
        PROVIDER_FAILED(502),
        /** The model declined to answer. */
        REFUSED(422),
        /** A tool call was invalid or failed. */
        TOOL_FAILED(500);

        private final int status;
        Reason(int status) { this.status = status; }
    }

    private final Reason reason;

    public BaobabAiException(Reason reason, String message) { this(reason, message, null); }
    public BaobabAiException(Reason reason, String message, Throwable cause) { super(message, cause); this.reason = reason; }

    public Reason getReason() { return reason; }
    @Override public int getStatusCode() { return reason.status; }
    @Override public String getStatusReason() { return reason.name(); }
    @Override public ErrorCode code() {
        return switch (reason) {
            case DISABLED, NOT_CONFIGURED, PROVIDER_AUTHENTICATION -> BaobabErrors.ASSISTANT_OFF;
            case LIMIT_REACHED -> BaobabErrors.ASSISTANT_LIMIT;
            case PROVIDER_RATE_LIMITED, PROVIDER_FAILED, REFUSED, TOOL_FAILED -> BaobabErrors.ASSISTANT_FAILED;
        };
    }
    @Override public String getErrorReason() { return reason.name(); }
}

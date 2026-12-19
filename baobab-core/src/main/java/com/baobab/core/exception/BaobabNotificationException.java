package com.baobab.core.exception;

/**
 * Notification failures share one exception with a stable reason. A channel throws it to say whether a delivery can
 * succeed on a later attempt ({@link #isRetryable()}); any other exception from a channel is retried.
 */
public class BaobabNotificationException extends BaobabException {
    public enum Reason {
        /** No enabled channel of the requested type, or the named channel does not exist. */
        NO_CHANNEL(409, false),
        /** The recipient has no address for the channel: no email for email, no phone for SMS. */
        NO_ADDRESS(422, false),
        /** The channel's settings are missing or invalid. */
        INVALID_SETTINGS(409, false),
        /** The request is invalid: no recipients, no content, an unknown event or recipient kind. */
        INVALID_REQUEST(400, false),
        /** The sender has sent too many notifications in the last minute. */
        RATE_LIMITED(429, false),
        /** The provider refused this message for good: a rejected address or a blocked destination. */
        REJECTED(422, false),
        /** The provider failed or could not be reached; a later attempt may work. */
        SEND_FAILED(502, true);

        private final int status;
        private final boolean retryable;
        Reason(int status, boolean retryable) { this.status = status; this.retryable = retryable; }
    }

    private final Reason reason;

    public BaobabNotificationException(Reason reason, String message) { this(reason, message, null); }
    public BaobabNotificationException(Reason reason, String message, Throwable cause) { super(message, cause); this.reason = reason; }

    public Reason getReason() { return reason; }
    public boolean isRetryable() { return reason.retryable; }
    @Override public int getStatusCode() { return reason.status; }
    @Override public String getStatusReason() { return reason.name(); }
    @Override public ErrorCode code() {
        return switch (reason) {
            case RATE_LIMITED -> BaobabErrors.TOO_MANY;
            case INVALID_REQUEST -> BaobabErrors.INVALID;
            case NO_CHANNEL, NO_ADDRESS, INVALID_SETTINGS, REJECTED, SEND_FAILED -> BaobabErrors.NOT_SENT;
        };
    }
    @Override public String getErrorReason() { return reason.name(); }
}

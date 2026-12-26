package com.baobab.core.exception;

/**
 * The document changed after the caller loaded it.
 */
public class BaobabConflictException extends BaobabException {

    public BaobabConflictException(String message) {
        super(message);
    }

    /** Keeps the cause, such as a database deadlock, for the log. */
    public BaobabConflictException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public int getStatusCode() {
        return 409;
    }

    @Override
    public String getStatusReason() {
        return "Conflict";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.CHANGED;
    }
}

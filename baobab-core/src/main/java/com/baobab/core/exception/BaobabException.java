package com.baobab.core.exception;

/**
 * Base unchecked exception for framework-level Baobab failures.
 */
public abstract class BaobabException extends RuntimeException {

    protected BaobabException(String message) {
        super(message);
    }

    protected BaobabException(String message, Throwable cause) {
        super(message, cause);
    }

    public abstract int getStatusCode();

    public abstract String getStatusReason();

    /** The short code people see, with its meaning. */
    public abstract ErrorCode code();

    public final String getErrorCode() {
        return code().code();
    }

    /** A stable word for programs, more exact than the code where one code covers several causes. */
    public String getErrorReason() {
        return code().reason();
    }
}

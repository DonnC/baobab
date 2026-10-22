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

    public abstract String getErrorCode();
}

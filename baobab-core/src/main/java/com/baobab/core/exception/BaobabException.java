package com.baobab.core.exception;

/**
 * Base unchecked exception for framework-level Baobab failures.
 */
public class BaobabException extends RuntimeException {

    public BaobabException(String message) {
        super(message);
    }

    public BaobabException(String message, Throwable cause) {
        super(message, cause);
    }
}

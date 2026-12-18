package com.baobab.core.exception;

/**
 * Framework-native validation failure used when document rules reject input.
 */
public class BaobabValidationException extends BaobabException {

    public BaobabValidationException(String message) {
        super(message);
    }

    public BaobabValidationException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public int getStatusCode() {
        return 400;
    }

    @Override
    public String getStatusReason() {
        return "Bad Request";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.INVALID;
    }
}

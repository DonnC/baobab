package com.baobab.core.exception;

/**
 * The document changed after the caller loaded it.
 */
public class BaobabConflictException extends BaobabException {

    public BaobabConflictException(String message) {
        super(message);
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

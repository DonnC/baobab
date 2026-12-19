package com.baobab.core.exception;

public class BaobabPersistenceException extends BaobabException {

    public BaobabPersistenceException(String message) {
        super(message);
    }

    public BaobabPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public int getStatusCode() {
        return 500;
    }

    @Override
    public String getStatusReason() {
        return "Internal Server Error";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.DATABASE;
    }
}

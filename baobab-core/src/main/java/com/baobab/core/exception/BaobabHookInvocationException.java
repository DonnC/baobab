package com.baobab.core.exception;

public class BaobabHookInvocationException extends BaobabException {

    public BaobabHookInvocationException(String message, Throwable cause) {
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
    public String getErrorCode() {
        return "ERR-BUS-004";
    }
}

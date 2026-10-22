package com.baobab.core.exception;

public class BaobabConfigurationException extends BaobabException {

    public BaobabConfigurationException(String message) {
        super(message);
    }

    public BaobabConfigurationException(String message, Throwable cause) {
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
        return "ERR-CFG-005";
    }
}

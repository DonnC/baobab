package com.baobab.core.exception;

public class BaobabNotFoundException extends BaobabException {

    public BaobabNotFoundException(String resourceType, String identifier) {
        super(resourceType + " " + identifier + " not found.");
    }

    @Override
    public int getStatusCode() {
        return 404;
    }

    @Override
    public String getStatusReason() {
        return "Not Found";
    }

    @Override
    public String getErrorCode() {
        return "ERR-RES-003";
    }
}

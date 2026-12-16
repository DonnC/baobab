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
    public ErrorCode code() {
        return BaobabErrors.NOT_FOUND;
    }
}

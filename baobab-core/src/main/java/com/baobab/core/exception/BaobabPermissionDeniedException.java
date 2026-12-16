package com.baobab.core.exception;

public class BaobabPermissionDeniedException extends BaobabException {

    public BaobabPermissionDeniedException(String message) {
        super(message);
    }

    @Override
    public int getStatusCode() {
        return 403;
    }

    @Override
    public String getStatusReason() {
        return "Forbidden";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.NOT_ALLOWED;
    }
}

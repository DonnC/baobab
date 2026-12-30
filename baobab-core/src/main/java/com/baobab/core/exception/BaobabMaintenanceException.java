package com.baobab.core.exception;

/**
 * The workspace is in maintenance (System Settings): changes are refused for everyone except System Managers until
 * it ends. Reading still works.
 */
public class BaobabMaintenanceException extends BaobabException {

    public BaobabMaintenanceException(String message) {
        super(message);
    }

    @Override
    public int getStatusCode() {
        return 423;
    }

    @Override
    public String getStatusReason() {
        return "Locked";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.MAINTENANCE;
    }
}

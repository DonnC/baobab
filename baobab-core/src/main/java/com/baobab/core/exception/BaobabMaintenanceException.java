package com.baobab.core.exception;

/**
 * The workspace is in maintenance (System Settings): changes are refused for everyone except System Managers until
 * it ends. Reading still works.
 */
public class BaobabMaintenanceException extends BaobabException {
    /**
     * Set on a request whose change was paused for maintenance, holding the message to show: a refusal that follows
     * from it is answered as maintenance rather than as a missing permission.
     */
    public static final String REQUEST_ATTRIBUTE = "baobab.maintenance";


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

package com.baobab.core.notification;

/** Status values of Notification and Notification Delivery records. */
public final class NotificationStatus {
    public static final String QUEUED = "Queued";
    public static final String SENDING = "Sending";
    public static final String SENT = "Sent";
    public static final String PARTLY_SENT = "Partly sent";
    public static final String RETRYING = "Retrying";
    public static final String FAILED = "Failed";
    public static final String SKIPPED = "Skipped";
    public static final String SUPPRESSED = "Suppressed";

    private NotificationStatus() {
    }
}

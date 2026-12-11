package com.baobab.core.notification;

/** Sends notifications. Use {@link com.baobab.core.Baobab#notify(String)} or inject this bean. */
public interface BaobabNotifications {
    /** A notification about a named event, such as {@code task.assigned}. */
    default NotificationBuilder notify(String event) {
        return new NotificationBuilder(this, event);
    }

    /** A notification whose subject, body and channels the code gives. */
    default NotificationBuilder notification() {
        return new NotificationBuilder(this, null);
    }

    /**
     * Records the notification in the caller's transaction and sends it after commit; a rolled-back save sends
     * nothing. Returns the Notification's name.
     */
    String send(NotificationRequest request);

    /** Records and sends now, on this thread, and reports each delivery. Failed deliveries are still retried later. */
    NotificationOutcome sendNow(NotificationRequest request);
}

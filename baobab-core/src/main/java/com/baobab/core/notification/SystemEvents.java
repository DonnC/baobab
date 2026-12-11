package com.baobab.core.notification;

/** Events the framework notifies about. Their wording can be replaced with Notification Templates. */
public final class SystemEvents {
    /** A background job someone started has failed; sent to that person. */
    public static final String JOB_FAILED = "baobab.job.failed";
    /** An import someone started has finished, with or without errors; sent to that person. */
    public static final String IMPORT_FINISHED = "baobab.import.finished";
    /** A person's password was changed, by them or by an administrator; sent to that person and cannot be muted. */
    public static final String PASSWORD_CHANGED = "baobab.user.password_changed";

    private SystemEvents() {
    }
}

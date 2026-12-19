package com.baobab.core.notification;

/** Events the framework notifies about. Their wording can be replaced with Notification Templates. */
public final class SystemEvents {
    /** A background job someone started has failed; sent to that person. */
    public static final String JOB_FAILED = "baobab.job.failed";
    /** An import someone started has finished, with or without errors; sent to that person. */
    public static final String IMPORT_FINISHED = "baobab.import.finished";
    /** A person's password was changed, by them or by an administrator; sent to that person and cannot be muted. */
    public static final String PASSWORD_CHANGED = "baobab.user.password_changed";

    /** A record was shared with someone, or with a role they hold; sent to the people it was shared with. */
    public static final String RECORD_SHARED = "baobab.record.shared";

    /** Someone was mentioned, in a comment or an app's own text; sent to them when they can open the record. */
    public static final String MENTIONED = "baobab.mention";

    private SystemEvents() {
    }
}

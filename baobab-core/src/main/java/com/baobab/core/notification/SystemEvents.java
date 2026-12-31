package com.baobab.core.notification;

/** Events the framework notifies about. Their wording can be replaced with Notification Templates. */
public final class SystemEvents {
    /** A background job someone started has failed; sent to that person. */
    public static final String JOB_FAILED = "baobab.job.failed";
    /** An import someone started has finished, with or without errors; sent to that person. */
    public static final String IMPORT_FINISHED = "baobab.import.finished";
    /** A report export finished: to the person who asked, with a link to the file. */
    public static final String REPORT_READY = "baobab.report.ready";
    /** A person's password was changed, by them or by an administrator; sent to that person and cannot be muted. */
    public static final String PASSWORD_CHANGED = "baobab.user.password_changed";
    /** Someone asked to reset a forgotten password; the one-time link, sent by email and cannot be muted. */
    public static final String PASSWORD_RESET = "baobab.user.password_reset";
    /** The site key was rotated, its stored secrets re-encrypted, or old keys retired; sent to System Managers and cannot be muted. */
    public static final String SITE_KEY = "baobab.site_key";

    /** A backup failed, or there was too little space for one; sent to System Managers and cannot be muted. */
    public static final String BACKUP = "baobab.backup";

    /** A record was shared with someone, or with a role they hold; sent to the people it was shared with. */
    public static final String RECORD_SHARED = "baobab.record.shared";
    /** A record's printout sent from its Print dialog or {@code Baobab.print().send}. */
    public static final String PRINTOUT = "baobab.printout";

    /** Someone was mentioned, in a comment or an app's own text; sent to them when they can open the record. */
    public static final String MENTIONED = "baobab.mention";

    /** An Announcement sent from Desk; shown as a banner until its end time. */
    public static final String ANNOUNCEMENT = "baobab.announcement";

    /** A workflow request is waiting for a decision; sent to the step's approvers and their delegates. */
    public static final String WORKFLOW_WAITING = "baobab.workflow.waiting";
    /** A request was returned to its maker; sent to the maker with the reason. */
    public static final String WORKFLOW_RETURNED = "baobab.workflow.returned";
    /** A request reached an approved final state; sent to its maker. */
    public static final String WORKFLOW_APPROVED = "baobab.workflow.approved";
    /** A request reached a rejected final state; sent to its maker. */
    public static final String WORKFLOW_REJECTED = "baobab.workflow.rejected";
    /** A decision is due soon (the state's remind_before); sent to the approvers still waiting. */
    public static final String WORKFLOW_REMINDER = "baobab.workflow.reminder";
    /** A step passed its due time; sent to the approvers still waiting and anyone its on_overdue names. */
    public static final String WORKFLOW_OVERDUE = "baobab.workflow.overdue";
    /** An overdue step was escalated, or a manager reassigned it; sent to the people who may now decide. */
    public static final String WORKFLOW_ESCALATED = "baobab.workflow.escalated";
    /** A step was put on hold or released; sent to its maker and approvers. */
    public static final String WORKFLOW_HELD = "baobab.workflow.held";
    public static final String WORKFLOW_LATE = "baobab.workflow.late";
    public static final String WORKFLOW_REASSIGNED = "baobab.workflow.reassigned";

    private SystemEvents() {
    }
}

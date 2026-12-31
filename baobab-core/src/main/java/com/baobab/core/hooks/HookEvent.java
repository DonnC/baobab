package com.baobab.core.hooks;

public enum HookEvent {
    BEFORE_VALIDATE,
    BEFORE_SAVE,
    AFTER_SAVE,
    BEFORE_DELETE,
    AFTER_DELETE,
    /** Before a workflow moves a record, in the same transaction; a hook may refuse by throwing. */
    WORKFLOW_TRANSITION,
    /** After a workflow moved a record. */
    WORKFLOW_TRANSITIONED,
    /** Before a final document is submitted, in the same transaction; a hook may refuse by throwing. */
    BEFORE_SUBMIT,
    /** After a record was submitted, in the same transaction: post what the record stands for here. */
    ON_SUBMIT,
    /** Before a submitted record is cancelled, in the same transaction; a hook may refuse by throwing. */
    BEFORE_CANCEL,
    /** After a record was cancelled, in the same transaction: undo here what {@link #ON_SUBMIT} did. */
    ON_CANCEL,
    /** After a cancelled record was amended into a new draft, in the same transaction; the hook gets the new draft. */
    ON_AMEND
}


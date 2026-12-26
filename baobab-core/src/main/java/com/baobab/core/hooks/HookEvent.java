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
    WORKFLOW_TRANSITIONED
}


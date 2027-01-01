package com.baobab.core.document;

/** One pass of a record through one state. A return or resubmission opens a new step, so earlier rounds stay as they were. */
public class WorkflowStep extends _WorkflowStep {
    public static final String INSTANCE = "instance";
    public static final String OPEN = "Open";
    public static final String DONE = "Done";
}

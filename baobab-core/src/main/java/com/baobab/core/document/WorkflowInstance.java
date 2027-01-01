package com.baobab.core.document;

/** Where one record is in its workflow: state, round and submission revision. Only the workflow engine writes it. */
public class WorkflowInstance extends _WorkflowInstance {
    public static final String REFERENCE_TYPE = "reference_type";
    public static final String REFERENCE_ID = "reference_id";
    public static final String STATUS = "status";
    public static final String ACTIVE = "Active";
    public static final String DONE = "Done";
}

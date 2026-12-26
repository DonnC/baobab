package com.baobab.core.document;

/** One decision on a workflow step: who, what, why, on which round and revision. Never changed after it is written. */
public class WorkflowAction extends _WorkflowAction {
    public static final String REFERENCE_TYPE = "reference_type";
    public static final String REFERENCE_ID = "reference_id";
    public static final String STEP = "step";
    public static final String IDEMPOTENCY_KEY = "idempotency_key";
}

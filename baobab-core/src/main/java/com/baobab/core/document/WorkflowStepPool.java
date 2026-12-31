package com.baobab.core.document;

/** One group of people who may act on an open step (<code>role:Name</code> or <code>user:email</code>), indexed so My approvals never expands a role into its users. */
public class WorkflowStepPool extends _WorkflowStepPool {
    public static final String STEP = "step";
    public static final String POOL_KEY = "pool_key";
    public static final String STATUS = "status";
    public static final String ENTERED_AT = "entered_at";
}

package com.baobab.core.document;

/** Lets one person decide another person's workflow approvals for a period, recorded as "for them, by me". */
public class WorkflowDelegation extends _WorkflowDelegation {
    public static final String DELEGATOR = "delegator";
    public static final String DELEGATE = "delegate";
    public static final String STARTS_ON = "starts_on";
    public static final String ENDS_ON = "ends_on";
    public static final String ENABLED = "enabled";
}

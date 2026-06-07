package com.baobab.core.utils;

public final class BaobabConstants {

    private BaobabConstants() {
    } // Prevent instantiation

    // System Fields
    public static final String FIELD_ID = "id";
    public static final String FIELD_NAME = "name";
    public static final String FIELD_TENANT_ID = "tenant_id";
    public static final String FIELD_OWNER = "owner";
    public static final String FIELD_CREATED_AT = "created_at";
    public static final String FIELD_MODIFIED_AT = "modified_at";
    public static final String FIELD_CREATED_BY = "created_by";
    public static final String FIELD_MODIFIED_BY = "modified_by";
    public static final String FIELD_DOCSTATUS = "docstatus";
    public static final String FIELD_VERSION = "version";
    public static final String FIELD_ADDITIONAL_DATA = "additional_data";

    // DocStatus Flags
    public static final int DOCSTATUS_DRAFT = 0;
    public static final int DOCSTATUS_SUBMITTED = 1;
    public static final int DOCSTATUS_CANCELLED = 2;

    // Job Statuses
    public static final String JOB_STATUS_QUEUED = "Queued";
    public static final String JOB_STATUS_RUNNING = "Running";
    public static final String JOB_STATUS_COMPLETED = "Completed";
    public static final String JOB_STATUS_FAILED = "Failed";

    // Common
    public static final String DEFAULT_TENANT = "default";
}

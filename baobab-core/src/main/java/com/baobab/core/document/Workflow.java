package com.baobab.core.document;

/**
 * A workflow version: shipped in an app's <code>baobab/workflows/*.workflow.json</code>, or made in Desk. A Draft can be
 * edited; publishing checks it and makes it the document's workflow in the workspace. One is Published per document
 * at a time; others are Disabled, never removed, so people can go back. A published definition never changes: a
 * changed file, or a new Draft of the same workflow, publishes the next version and retires the old one.
 */
public class Workflow extends _Workflow {
    public static final String WORKFLOW_NAME = "workflow_name";
    public static final String DOCUMENT_TYPE = "document_type";
    public static final String STATUS = "status";
    public static final String PUBLISHED = "Published";
    public static final String RETIRED = "Retired";
    public static final String DRAFT = "Draft";
    public static final String DISABLED = "Disabled";
    public static final String APP = "app";
    /** The editor a Desk-made workflow uses: the guided tables, or its JSON. */
    public static final String GUIDED = "Guided";
    public static final String JSON = "JSON";
}

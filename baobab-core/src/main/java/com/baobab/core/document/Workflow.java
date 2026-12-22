package com.baobab.core.document;

/** A published workflow version, read from an app's <code>baobab/workflows/*.workflow.json</code>. Versions never change; a changed file publishes the next one. */
public class Workflow extends _Workflow {
    public static final String WORKFLOW_NAME = "workflow_name";
    public static final String DOCUMENT_TYPE = "document_type";
    public static final String STATUS = "status";
    public static final String PUBLISHED = "Published";
    public static final String RETIRED = "Retired";
}

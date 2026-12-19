package com.baobab.core.audit;

/** App beans can narrow automatic capture. Explicit trusted event submissions remain available. */
public interface AuditCapturePolicy {
    default boolean captureRequest(String method, String path) { return true; }
    default boolean captureDocument(String documentType) { return true; }
}

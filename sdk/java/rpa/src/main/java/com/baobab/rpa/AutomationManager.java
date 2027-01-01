package com.baobab.rpa;

import java.util.List;
import java.util.Map;

/** The same management contract for native Baobab apps and independent Java applications. */
public interface AutomationManager {
    default Map<String, Object> start(String workflow, String version, String businessKey, Map<String, Object> input) {
        return start(workflow, version, businessKey, input, StartOptions.NONE);
    }
    /** Starts a run, optionally about a document or as part of another run. The same business key returns the same run. */
    Map<String, Object> start(String workflow, String version, String businessKey, Map<String, Object> input, StartOptions options);
    /** Bots by any part of their name, title, description or owning app, and by the document type they work on; either may be null. */
    List<Map<String, Object>> bots(String search, String document);
    Map<String, Object> get(String runId);
    default RunStatus status(String runId) { return RunStatus.from(get(runId)); }
    Map<String, Object> pause(String runId);
    Map<String, Object> resume(String runId);
    Map<String, Object> stop(String runId);
    Map<String, Object> updateData(String runId, long expectedRevision, Map<String, Object> data);
}

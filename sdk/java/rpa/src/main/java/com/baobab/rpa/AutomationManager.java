package com.baobab.rpa;

import java.util.Map;

/** The same management contract for native Baobab apps and independent Java applications. */
public interface AutomationManager {
    Map<String, Object> start(String workflow, String version, String businessKey, Map<String, Object> input);
    Map<String, Object> get(String runId);
    default RunStatus status(String runId) { return RunStatus.from(get(runId)); }
    Map<String, Object> pause(String runId);
    Map<String, Object> resume(String runId);
    Map<String, Object> stop(String runId);
    Map<String, Object> updateData(String runId, long expectedRevision, Map<String, Object> data);
}

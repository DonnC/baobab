package com.baobab.core.automation;

import java.util.Map;

public record AutomationStepContext(Map<String, Object> input, Map<String, Object> checkpoint,
                                    Map<String, Map<String, Object>> outputs,
                                    String operationKey, Object resource, Runnable controlCheck,
                                    java.util.function.Consumer<Map<String, Object>> checkpointWriter) {
    public void checkControl() { controlCheck.run(); }
    public <T> T resource(Class<T> type) { return type.cast(resource); }
    public void saveCheckpoint(Map<String, Object> value) { checkpointWriter.accept(value); }
    public String runId() { return operationKey.substring(0, operationKey.indexOf(':')); }
}

package com.baobab.core.automation;

import com.baobab.rpa.JsonSnapshot;
import java.util.Map;
import java.util.function.Consumer;

/** A run-scoped context; no shared static data or browser state. */
public record AutomationStepContext(Map<String, Object> input, Map<String, Object> checkpoint,
                                    Map<String, Map<String, Object>> outputs,
                                    String operationKey, Object resource, Runnable controlCheck,
                                    Consumer<Map<String, Object>> checkpointWriter,
                                    Map<String, Object> data, Map<String,Object> metadata) {
    public AutomationStepContext(Map<String,Object> input, Map<String,Object> checkpoint,
            Map<String,Map<String,Object>> outputs, String operationKey, Object resource, Runnable controlCheck,
            Consumer<Map<String,Object>> checkpointWriter, Map<String,Object> data) {
        this(input,checkpoint,outputs,operationKey,resource,controlCheck,checkpointWriter,data,Map.of());
    }
    public AutomationStepContext(Map<String, Object> input, Map<String, Object> checkpoint,
            Map<String, Map<String, Object>> outputs, String operationKey, Object resource, Runnable controlCheck,
            Consumer<Map<String, Object>> checkpointWriter) {
        this(input, checkpoint, outputs, operationKey, resource, controlCheck, checkpointWriter, Map.of(), Map.of());
    }
    public AutomationStepContext {
        input = JsonSnapshot.copy(input);
        checkpoint = JsonSnapshot.copy(checkpoint);
        outputs = JsonSnapshot.copy(outputs);
        data = JsonSnapshot.copy(data);
        metadata = JsonSnapshot.copy(metadata);
    }
    public void checkControl() { controlCheck.run(); }
    public <T> T resource(Class<T> type) { return type.cast(resource); }
    public void saveCheckpoint(Map<String, Object> value) { checkpointWriter.accept(value); }
    public AutomationStepContext withResource(Object value) {
        return new AutomationStepContext(input, checkpoint, outputs, operationKey, value, controlCheck, checkpointWriter, data, metadata);
    }
    public AutomationStepContext withData(Map<String, Object> value) {
        return new AutomationStepContext(input, checkpoint, outputs, operationKey, resource, controlCheck, checkpointWriter, value, metadata);
    }
    public AutomationStepContext withMetadata(Map<String,Object> value) {
        return new AutomationStepContext(input,checkpoint,outputs,operationKey,resource,controlCheck,checkpointWriter,data,value);
    }
    public String runId() { int separator=operationKey.indexOf(':'); return separator<0 ? operationKey : operationKey.substring(0,separator); }
}

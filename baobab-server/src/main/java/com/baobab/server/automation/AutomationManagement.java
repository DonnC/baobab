package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.rpa.AutomationManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.util.Map;

/** Injectable by any native Baobab app; external Java uses AutomationClient for this same contract. */
@Service
@ConditionalOnProperty(name="baobab.automation.enabled",havingValue="true")
public class AutomationManagement implements AutomationManager {
    private final AutomationEngine engine;
    private final AutomationCatalog catalog;
    private final ObjectMapper mapper;
    public AutomationManagement(AutomationEngine engine, AutomationCatalog catalog, ObjectMapper mapper) {
        this.engine=engine; this.catalog=catalog; this.mapper=mapper;
    }
    public Map<String,Object> start(String workflow, String version, String key, Map<String,Object> input) {
        AutomationAuthorization.operator();
        var definition=catalog.definitions().stream().filter(d -> d.name().equals(workflow) && d.version().equals(version)).toList();
        if (definition.size()!=1) throw new AutomationValidationException("UNKNOWN_WORKFLOW","Exactly one registered workflow is required");
        return execute(()->engine.submit(definition.get(0), key, input));
    }
    public Map<String,Object> get(String id) {
        // Full snapshots contain input/checkpoints; the management SDK deliberately requires operator access.
        AutomationAuthorization.operator(); return snapshot(engine.get(id));
    }
    public Map<String,Object> pause(String id) { return control(id,AutomationRun.Control.PAUSE); }
    public Map<String,Object> resume(String id) { return control(id,AutomationRun.Control.RUN); }
    public Map<String,Object> stop(String id) { return control(id,AutomationRun.Control.STOP); }
    private Map<String,Object> control(String id, AutomationRun.Control control) {
        AutomationAuthorization.operator(); return execute(()->engine.control(id,control));
    }
    public Map<String,Object> updateData(String id, long revision, Map<String,Object> data) {
        AutomationAuthorization.operator(); return execute(()->engine.updateData(id,revision,data));
    }
    private Map<String,Object> execute(java.util.function.Supplier<AutomationRun> operation) {
        try { return snapshot(operation.get()); }
        catch (IllegalStateException conflict) {
            throw new AutomationValidationException("AUTOMATION_STATE_CONFLICT",conflict.getMessage());
        }
    }
    private Map<String,Object> snapshot(AutomationRun run) { return mapper.convertValue(run,new com.fasterxml.jackson.core.type.TypeReference<>() {}); }
}

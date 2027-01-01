package com.baobab.server.automation;

import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.Objects;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.automation.*;
import com.baobab.rpa.AutomationManager;
import com.baobab.rpa.StartOptions;
import java.util.List;
import java.util.function.Supplier;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.util.Map;

/** {@code Baobab.bots()} and injectable by any native Baobab app; external Java uses AutomationClient for this same contract. */
@Service
@ConditionalOnProperty(name="baobab.automation.enabled",havingValue="true")
public class AutomationManagement implements AutomationManager {
    private final AutomationEngine engine;
    private final AutomationCatalog catalog;
    private final ObjectMapper mapper;
    private final AutomationBots bots;
    private final JdbcAutomationStore store;
    private final BaobabSecurityService security;
    public AutomationManagement(AutomationEngine engine, AutomationCatalog catalog, AutomationBots bots, ObjectMapper mapper,
                                JdbcAutomationStore store, BaobabSecurityService security) {
        this.engine=engine; this.catalog=catalog; this.bots=bots; this.mapper=mapper; this.store=store; this.security=security;
    }
    public Map<String,Object> start(String workflow, String version, String key, Map<String,Object> input, StartOptions options) {
        var definition=bots.resolve(workflow, version); // No version: the latest.
        var origin=AutomationStartAuthorization.authorize(definition, options.parentRun(), options.referenceType(), options.reference(),
                roles());
        // A login or other shared resource the bot names must exist before a run can wait for it.
        definition.nodes().values().stream().map(AutomationDefinition.Node::resource).filter(Objects::nonNull).distinct().forEach(store::registerResource);
        String businessKey = key == null || key.isBlank() ? "run:" + UUID.randomUUID() : key;
        return execute(()->engine.submit(definition, businessKey, input == null ? Map.of() : input, origin));
    }
    /** The request's roles, and the user's stored ones: a bot's step runs as its user without roles in the context. */
    private Set<String> roles() {
        var roles = new HashSet<>(TenantContext.requireCurrent().roles());
        if (security != null) roles.addAll(security.currentSnapshot().roles());
        return roles;
    }
    public boolean busy(String workflow) {
        return store.active(TenantContext.requireCurrent().tenantId(), workflow);
    }
    public List<Map<String,Object>> bots(String search, String document) {
        AutomationAuthorization.reader();
        return bots.search(search, document).stream().map(bot -> {
            Map<String,Object> row = mapper.convertValue(bot, new TypeReference<>() {});
            row.remove("definition");
            return row;
        }).toList();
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
    private Map<String,Object> execute(Supplier<AutomationRun> operation) {
        try { return snapshot(operation.get()); }
        catch (IllegalStateException conflict) {
            throw new AutomationValidationException("AUTOMATION_STATE_CONFLICT",conflict.getMessage());
        }
    }
    private Map<String,Object> snapshot(AutomationRun run) { return mapper.convertValue(run,new TypeReference<>() {}); }
}

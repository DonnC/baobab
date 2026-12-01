package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Native app beans and operator-approved external descriptors; external bots need no Java wrapper. */
@Service
@ConditionalOnProperty(name="baobab.automation.enabled", havingValue="true")
public class AutomationCatalog {
    public record Registration(AutomationDefinition definition, String principal, String runtime) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ObjectProvider<AutomationDefinition> nativeDefinitions;
    private final ObjectProvider<AutomationWorkerGrant> nativeGrants;
    public AutomationCatalog(JdbcTemplate jdbc, ObjectMapper mapper, ObjectProvider<AutomationDefinition> definitions,
            ObjectProvider<AutomationWorkerGrant> grants) {
        this.jdbc=jdbc; this.mapper=mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.nativeDefinitions=definitions; this.nativeGrants=grants;
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_automation_external (tenant VARCHAR(120) NOT NULL, workflow VARCHAR(120) NOT NULL, version VARCHAR(200) NOT NULL, principal VARCHAR(200) NOT NULL, runtime VARCHAR(20) NOT NULL, definition TEXT NOT NULL, PRIMARY KEY(tenant,workflow,version))");
    }
    public List<AutomationDefinition> definitions() {
        var all = new ArrayList<>(nativeDefinitions.orderedStream().toList());
        all.addAll(registrations().stream().map(Registration::definition).toList());
        return List.copyOf(all);
    }
    public List<AutomationWorkerGrant> grants() {
        var all = new ArrayList<>(nativeGrants.orderedStream().toList());
        String tenant=TenantContext.requireTenantId();
        registrations().forEach(r -> all.add(new AutomationWorkerGrant(tenant,r.principal(),
            r.definition().nodes().values().stream().map(AutomationDefinition.Node::implementation).collect(java.util.stream.Collectors.toSet()),r.runtime())));
        return List.copyOf(all);
    }
    public List<Registration> registrations() {
        return jdbc.query("SELECT definition,principal,runtime FROM baobab_automation_external WHERE tenant=? ORDER BY workflow,version",
            (rs,n) -> new Registration(decode(rs.getString(1)),rs.getString(2),rs.getString(3)),TenantContext.requireTenantId());
    }
    @Transactional public Registration register(Registration request, AutomationEngine engine) {
        AutomationAuthorization.operator();
        if (request == null || request.definition()==null || request.definition().nodes().size()>100
                || request.principal()==null || request.principal().isBlank() || request.principal().length()>200
                || request.runtime()==null || !Set.of("python","java","external").contains(request.runtime()))
            throw new AutomationValidationException("INVALID_REGISTRATION","A bounded workflow, principal and runtime are required");
        var definition=request.definition();
        var staticIds=nativeDefinitions.orderedStream().flatMap(d -> d.nodes().values().stream()).map(AutomationDefinition.Node::implementation).collect(java.util.stream.Collectors.toSet());
        if (nativeDefinitions.orderedStream().anyMatch(d -> d.name().equals(definition.name()))
                || definition.nodes().values().stream().anyMatch(n -> staticIds.contains(n.implementation())))
            throw new AutomationValidationException("NATIVE_WORKFLOW_COLLISION","External registration cannot shadow a native workflow or implementation");
        engine.registerDefinition(definition);
        String json=encode(definition), tenant=TenantContext.requireTenantId();
        var previous=jdbc.queryForList("SELECT definition FROM baobab_automation_external WHERE tenant=? AND workflow=? AND version=? FOR UPDATE",String.class,tenant,definition.name(),definition.version());
        if (!previous.isEmpty() && !encode(decode(previous.get(0))).equals(json))
            throw new AutomationValidationException("IMMUTABLE_DEFINITION","Change the configured version before publishing a changed workflow");
        if (previous.isEmpty()) jdbc.update("INSERT INTO baobab_automation_external(tenant,workflow,version,principal,runtime,definition) VALUES(?,?,?,?,?,?)",tenant,definition.name(),definition.version(),request.principal(),request.runtime(),json);
        else jdbc.update("UPDATE baobab_automation_external SET principal=?,runtime=? WHERE tenant=? AND workflow=? AND version=?",request.principal(),request.runtime(),tenant,definition.name(),definition.version());
        return request;
    }
    private AutomationDefinition decode(String value) {
        try { return mapper.readValue(value,AutomationDefinition.class); }
        catch (java.io.IOException failure) { throw new IllegalStateException("Invalid stored automation definition",failure); }
    }
    private String encode(AutomationDefinition value) {
        try { return mapper.writeValueAsString(value); }
        catch (java.io.IOException failure) { throw new AutomationValidationException("INVALID_DEFINITION","Definition must be JSON serializable"); }
    }
}

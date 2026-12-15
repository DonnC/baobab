package com.baobab.server.automation;

import tools.jackson.core.JacksonException;
import com.baobab.core.automation.*;
import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.cache.CacheScope;
import com.baobab.core.cache.InMemoryBaobabCacheManager;
import com.baobab.core.security.TenantContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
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
    /** Workers check their grants on every claim, heartbeat and checkpoint; reading registrations each time is wasted work. */
    private final BaobabCacheRegion cache;
    static final java.time.Duration CACHE_TTL = java.time.Duration.ofSeconds(10);
    private static final String REGISTRATIONS = "registrations";
    private final java.util.concurrent.atomic.AtomicLong generation = new java.util.concurrent.atomic.AtomicLong();

    /** Changes whenever this server publishes a bot, so caches built from the catalogue know to rebuild. */
    public long generation() { return generation.get(); }

    public AutomationCatalog(JdbcAutomationStore store, JdbcTemplate jdbc, ObjectMapper mapper, ObjectProvider<AutomationDefinition> definitions,
            ObjectProvider<AutomationWorkerGrant> grants, ObjectProvider<BaobabCacheManager> caches) {
        // The store owns the automation tables; requiring it makes sure they exist first.
        java.util.Objects.requireNonNull(store);
        this.jdbc=jdbc; this.mapper=mapper.rebuild().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
        this.nativeDefinitions=definitions; this.nativeGrants=grants;
        this.cache=caches.getIfAvailable(InMemoryBaobabCacheManager::new).region("automation-catalog", CacheScope.TENANT);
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
    @SuppressWarnings("unchecked")
    public List<Registration> registrations() {
        var cached = cache.get(REGISTRATIONS);
        if (cached.isPresent()) return (List<Registration>) cached.get();
        List<Registration> loaded = List.copyOf(jdbc.query("SELECT definition,principal,runtime FROM baobab_automation_external WHERE tenant=? ORDER BY workflow,version",
            (rs,n) -> new Registration(decode(rs.getString(1)),rs.getString(2),rs.getString(3)),TenantContext.requireTenantId()));
        cache.put(REGISTRATIONS, loaded, CACHE_TTL);
        return loaded;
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
        cache.evict(REGISTRATIONS);
        generation.incrementAndGet();
        return request;
    }
    private AutomationDefinition decode(String value) {
        try { return mapper.readValue(value,AutomationDefinition.class); }
        catch (JacksonException failure) { throw new IllegalStateException("Invalid stored automation definition",failure); }
    }
    private String encode(AutomationDefinition value) {
        try { return mapper.writeValueAsString(value); }
        catch (JacksonException failure) { throw new AutomationValidationException("INVALID_DEFINITION","Definition must be JSON serializable"); }
    }
}

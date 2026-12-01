package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping(value="/api/automation", headers="X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name="baobab.automation.enabled", havingValue="true")
public class AutomationMonitoring extends AutomationEndpoint {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ObjectProvider<AutomationDefinition> definitions;
    private final ObjectProvider<AutomationWorkerGrant> grants;
    private final ObjectProvider<AutomationStep> nativeSteps;
    private AutomationCatalog catalog;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void catalog(AutomationCatalog value) { catalog = value; }
    public AutomationMonitoring(JdbcAutomationStore store, JdbcTemplate jdbc, ObjectMapper mapper,
            ObjectProvider<AutomationDefinition> definitions, ObjectProvider<AutomationWorkerGrant> grants,
            ObjectProvider<AutomationStep> nativeSteps) {
        this.jdbc=jdbc; this.mapper=mapper; this.definitions=definitions; this.grants=grants; this.nativeSteps=nativeSteps;
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_automation_worker (tenant VARCHAR(120) NOT NULL, principal VARCHAR(200) NOT NULL, incarnation VARCHAR(200) NOT NULL, label VARCHAR(140) NOT NULL, implementations TEXT NOT NULL, last_seen VARCHAR(40) NOT NULL, PRIMARY KEY(tenant,principal,incarnation))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS baobab_automation_worker_seen ON baobab_automation_worker(tenant,last_seen)");
    }
    public record Presence(String incarnation, String label, Set<String> implementations) {}
    public record Worker(String principal, String incarnation, String label, String runtime, String lastSeen, boolean online, Set<String> implementations) {}
    public record Bot(String name, String version, String runtime, int steps, long runs) {}
    public record Overview(long total, Map<String,Long> states, long last24Hours, double completionRate,
                           int nativeImplementations, List<Worker> workers, List<Bot> bots) {}
    @PostMapping("/workers/heartbeat") public Map<String,Boolean> heartbeat(@RequestBody Presence body) {
        if (body.incarnation()==null || !body.incarnation().matches("[a-zA-Z0-9_.-]{1,200}") || body.label()==null || body.label().isBlank()
                || body.label().length()>140 || body.implementations()==null || body.implementations().isEmpty() || body.implementations().size()>100)
            throw new IllegalArgumentException("Invalid worker presence");
        body.implementations().forEach(i -> AutomationAuthorization.worker(grants,catalog,i));
        String tenant=TenantContext.requireTenantId(), user=TenantContext.requireCurrent().userId(), now=Instant.now().toString();
        String json;
        try { json=mapper.writeValueAsString(new TreeSet<>(body.implementations())); }
        catch (Exception e) { throw new IllegalArgumentException("Invalid worker implementations"); }
        int changed=jdbc.update("UPDATE baobab_automation_worker SET label=?,implementations=?,last_seen=? WHERE tenant=? AND principal=? AND incarnation=?",body.label(),json,now,tenant,user,body.incarnation());
        if (changed==0) try { jdbc.update("INSERT INTO baobab_automation_worker VALUES(?,?,?,?,?,?)",tenant,user,body.incarnation(),body.label(),json,now); }
        catch (DuplicateKeyException race) { jdbc.update("UPDATE baobab_automation_worker SET label=?,implementations=?,last_seen=? WHERE tenant=? AND principal=? AND incarnation=?",body.label(),json,now,tenant,user,body.incarnation()); }
        jdbc.update("DELETE FROM baobab_automation_worker WHERE tenant=? AND last_seen<?",tenant,Instant.now().minus(Duration.ofDays(30)).toString());
        return Map.of("accepted",true);
    }
    @GetMapping("/overview") public Overview overview() {
        AutomationAuthorization.reader(); String tenant=TenantContext.requireTenantId();
        Map<String,Long> states=new LinkedHashMap<>();
        jdbc.query("SELECT state,COUNT(*) AS n FROM baobab_automation_run WHERE tenant=? GROUP BY state",rs -> { states.put(rs.getString(1),rs.getLong(2)); },tenant);
        long total=states.values().stream().mapToLong(Long::longValue).sum();
        long terminal=states.getOrDefault("COMPLETED",0L)+states.getOrDefault("FAILED",0L)+states.getOrDefault("STOPPED",0L);
        var natives=nativeSteps.orderedStream().map(AutomationStep::implementation).collect(java.util.stream.Collectors.toSet());
        Map<String,Long> workflows=new HashMap<>();
        jdbc.query("SELECT workflow,COUNT(*) AS n FROM baobab_automation_run WHERE tenant=? GROUP BY workflow",rs -> { workflows.put(rs.getString(1),rs.getLong(2)); },tenant);
        List<Worker> workers=jdbc.query("SELECT * FROM baobab_automation_worker WHERE tenant=? ORDER BY last_seen DESC LIMIT 200",(rs,row)-> {
            Set<String> implementations;
            try { implementations=mapper.readValue(rs.getString("implementations"),new com.fasterxml.jackson.core.type.TypeReference<Set<String>>(){}); }
            catch(Exception e) { throw new IllegalStateException("Invalid stored presence",e); }
            String seen=rs.getString("last_seen"), principal=rs.getString("principal");
            return new Worker(principal,rs.getString("incarnation"),rs.getString("label"),kind(implementations,natives,tenant,principal),seen,
                Instant.parse(seen).isAfter(Instant.now().minusSeconds(90)),implementations);
        },tenant);
        var available = catalog == null ? definitions.orderedStream() : catalog.definitions().stream();
        var bots=available.map(d -> new Bot(d.name(),d.version(),kind(d.nodes().values().stream().map(AutomationDefinition.Node::implementation).collect(java.util.stream.Collectors.toSet()),natives,tenant,null),d.nodes().size(),workflows.getOrDefault(d.name(),0L))).toList();
        Long recent=jdbc.queryForObject("SELECT COUNT(*) FROM baobab_automation_run WHERE tenant=? AND created_at>=?",Long.class,tenant,
            new java.time.format.DateTimeFormatterBuilder().appendInstant(9).toFormatter().format(Instant.now().minus(Duration.ofDays(1))));
        return new Overview(total,states,recent==null?0:recent,terminal==0?0:100.0*states.getOrDefault("COMPLETED",0L)/terminal,natives.size(),workers,bots);
    }
    private String kind(Set<String> implementations, Set<String> natives, String tenant, String principal) {
        Set<String> kinds=new HashSet<>();
        for(String implementation:implementations) {
            if(natives.contains(implementation)) kinds.add("in_app");
            var available = catalog == null ? grants.orderedStream() : catalog.grants().stream();
            available.filter(g -> g.tenant().equals(tenant) && (principal==null || g.principal().equals(principal)) && g.implementations().contains(implementation)).forEach(g -> kinds.add(g.runtime()));
        }
        return kinds.isEmpty()?"unassigned":kinds.size()==1?kinds.iterator().next():"hybrid";
    }
}

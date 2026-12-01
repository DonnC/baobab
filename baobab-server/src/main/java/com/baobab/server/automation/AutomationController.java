package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(value = "/api/automation", headers = "X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class AutomationController extends AutomationEndpoint {
    private final AutomationEngine engine;
    private final JdbcAutomationStore store;
    private final ObjectProvider<AutomationDefinition> definitions;
    private final ObjectProvider<AutomationWorkerGrant> grants;
    private AutomationCatalog catalog;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void catalog(AutomationCatalog value) { catalog = value; }
    private List<AutomationDefinition> registeredDefinitions() { return catalog == null ? definitions.orderedStream().toList() : catalog.definitions(); }
    public AutomationController(AutomationEngine engine, JdbcAutomationStore store, ObjectProvider<AutomationDefinition> definitions,
            ObjectProvider<AutomationWorkerGrant> grants) {
        this.engine = engine; this.store = store; this.definitions = definitions; this.grants = grants;
    }
    public record Submission(String workflow, String version, String instanceKey, Map<String, Object> input) {}
    public record Claim(String implementation, String incarnation, int leaseSeconds, java.util.Set<String> environment) {
        public Claim(String implementation, String incarnation, int leaseSeconds) { this(implementation, incarnation, leaseSeconds, java.util.Set.of()); }
        public Claim { environment = environment == null ? java.util.Set.of() : java.util.Set.copyOf(environment); }
    }
    public record Result(String assignmentId, String incarnation, String messageId, StepResult result) {}
    public record Renewal(String assignmentId, String incarnation, int leaseSeconds) {}
    public record Release(String assignmentId, String incarnation, boolean cleaned) {}
    public record Wake(String eventId, String key) {}
    public record Checkpoint(String assignmentId, String incarnation, String messageId, long sequence, Map<String, Object> checkpoint) {}
    public record Reconcile(boolean effectConfirmed, StepResult result, String evidence) {}
    public record Receipt(String state, long revision, boolean cleanupRequired) {}

    @GetMapping("/access") public Map<String, Boolean> access() {
        return Map.of("enabled", true, "read", canRead(), "operate", canOperate());
    }
    @GetMapping("/definitions") public List<AutomationDefinition> definitions() { reader(); return registeredDefinitions(); }
    @PostMapping("/external/workflows") public AutomationCatalog.Registration register(@RequestBody AutomationCatalog.Registration body) {
        operator();
        if (catalog == null) throw new IllegalStateException("External workflow registration is unavailable");
        return catalog.register(body, engine);
    }
    public record DataUpdate(long expectedRevision, Map<String,Object> data) {}
    @PostMapping("/runs/{id}/data") public AutomationRun updateData(@PathVariable String id, @RequestBody DataUpdate body) {
        operator(); return engine.updateData(id, body.expectedRevision(), body.data());
    }
    public record Summary(String id, String workflow, String version, String state, String control, String node, String reason, String createdAt, String updatedAt, long revision, long pendingDeliveries, String instanceKey) {}
    public List<Summary> list(int limit, int offset) { return list(limit,offset,null,null); }
    @GetMapping("/runs") public List<Summary> list(@RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required=false) String state, @RequestParam(required=false) String workflow) {
        reader();
        return store.list(TenantContext.requireTenantId(), limit, offset,state,workflow).stream().map(r -> new Summary(r.id, r.definition.name(), r.definition.version(), r.state.name(), r.control.name(), r.node, r.reason,
            r.createdAt, r.updatedAt, r.revision, r.deliveries.stream().filter(d -> !d.state().equals("DELIVERED")).count(),r.instanceKey)).toList();
    }
    @PostMapping("/runs") public AutomationRun submit(@RequestBody Submission body) {
        operator();
        var matches = registeredDefinitions().stream().filter(d -> d.name().equals(body.workflow()) && d.version().equals(body.version())).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("Exactly one registered definition required");
        matches.get(0).nodes().values().stream().map(AutomationDefinition.Node::resource).filter(java.util.Objects::nonNull).distinct().forEach(store::registerResource);
        return engine.submit(matches.get(0), body.instanceKey(), body.input());
    }
    @GetMapping("/runs/{id}") public AutomationRun read(@PathVariable String id) {
        reader(); var run = engine.get(id);
        if (!canOperate()) {
            run.input = Map.of(); run.outputs = Map.of(); run.checkpoint = Map.of(); run.pendingResult = null; run.rejectedResult = null; run.lateResults = Map.of();
            run.evidence = List.of(); run.data = Map.of();
            run.deliveries = run.deliveries.stream().map(d -> new AutomationRun.Delivery(d.id(), d.destination(), Map.of(), d.state(), d.attempts(), d.retryAt(), d.owner(), d.leaseUntil())).toList();
        }
        return run;
    }
    // Native handlers run on bounded app-owned execution capacity, never on a request thread.
    @PostMapping("/runs/{id}/claim") public Map<String, Object> claim(@PathVariable String id, @RequestBody Claim body) {
        worker(body.implementation());
        var assignment = engine.claim(id, principal(), body.incarnation(), body.implementation(), body.leaseSeconds(), body.environment());
        var run = engine.get(id);
        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("assignment", assignment); response.put("input", run.input); response.put("checkpoint", run.checkpoint);
        response.put("outputs", run.outputs);
        response.put("data", run.data);
        response.put("metadata",Map.of("runId",id,"tenant",run.tenant,"actor",run.actor));
        response.put("resource", run.resource);
        response.put("resourceProvider", run.resourceProvider==null?run.resource:run.resourceProvider);
        response.put("runId", id);
        return response;
    }
    @PostMapping("/claims") public Map<String, Object> next(@RequestBody Claim body) {
        worker(body.implementation());
        for (var run : store.pending(TenantContext.requireTenantId(), 200)) {
            if (!run.tenant.equals(TenantContext.requireTenantId()) || run.state != AutomationRun.State.READY
                || !run.definition.nodes().get(run.node).implementation().equals(body.implementation())) continue;
            try { return claim(run.id, body); } catch (IllegalStateException unavailable) { /* Another owner or backoff. */ }
        }
        return Map.of();
    }
    @PostMapping("/runs/{id}/checkpoint") public Receipt checkpoint(@PathVariable String id, @RequestBody Checkpoint body) {
        assignedWorker(id, body.assignmentId());
        return receipt(engine.checkpoint(id, body.assignmentId(), principal(), body.incarnation(), body.messageId(), body.sequence(), body.checkpoint()));
    }
    @PostMapping("/runs/{id}/result") public Receipt result(@PathVariable String id, @RequestBody Result body) {
        assignedWorker(id, body.assignmentId());
        return receipt(engine.result(id, body.assignmentId(), principal(), body.incarnation(), body.messageId(), body.result()));
    }
    @PostMapping("/runs/{id}/heartbeat") public Map<String, Object> heartbeat(@PathVariable String id, @RequestBody Renewal body) {
        assignedWorker(id, body.assignmentId());
        var run = engine.heartbeat(id, body.assignmentId(), principal(), body.incarnation(), body.leaseSeconds());
        return Map.of("control", run.control.name(), "expiresAt", run.active.expiresAt());
    }
    @PostMapping("/runs/{id}/release") public Receipt release(@PathVariable String id, @RequestBody Release body) {
        assignedWorker(id, body.assignmentId());
        return receipt(engine.release(id, body.assignmentId(), principal(), body.incarnation(), body.cleaned()));
    }
    @PostMapping("/runs/{id}/control/{control}") public AutomationRun control(@PathVariable String id, @PathVariable AutomationRun.Control control) {
        operator(); return engine.control(id, control);
    }
    @PostMapping("/runs/{id}/events") public AutomationRun event(@PathVariable String id, @RequestBody Wake body) {
        operator(); return engine.event(id, body.eventId(), body.key());
    }
    @PostMapping("/runs/{id}/tick") public AutomationRun tick(@PathVariable String id) {
        operator(); engine.expire(id); return engine.wake(id);
    }
    @PostMapping("/runs/{id}/reconcile") public AutomationRun reconcile(@PathVariable String id, @RequestBody Reconcile body) {
        operator(); return engine.reconcile(id, body.effectConfirmed(), body.result(), body.evidence());
    }
    @PostMapping("/runs/{id}/cleanup") public AutomationRun cleanup(@PathVariable String id, @RequestBody Map<String, String> body) {
        operator(); return engine.confirmResourceCleanup(id, body.get("evidence"));
    }
    @PostMapping("/runs/{id}/retry") public AutomationRun retry(@PathVariable String id, @RequestBody Map<String, String> body) {
        operator(); return engine.retryBlocked(id, body.get("evidence"));
    }
    @PostMapping("/runs/{id}/deadline") public AutomationRun deadline(@PathVariable String id, @RequestBody Map<String, String> body) {
        operator(); return engine.deadline(id, body.get("at"));
    }
    @PostMapping("/runs/{id}/deliveries/{delivery}/retry") public AutomationRun retryDelivery(@PathVariable String id, @PathVariable String delivery, @RequestBody Map<String, String> body) {
        operator(); return engine.retryDelivery(id, delivery, body.get("evidence"));
    }
    @PostMapping("/runs/{id}/timed-event") public AutomationRun timedEvent(@PathVariable String id, @RequestBody Map<String, String> body) {
        operator(); return engine.event(id, body.get("eventId"), body.get("key"), body.get("expiresAt"));
    }
    private void assignedWorker(String id, String assignment) {
        AutomationAuthorization.assigned(engine,grants,catalog,id,assignment);
    }
    private void worker(String implementation) {
        AutomationAuthorization.worker(grants,catalog,implementation);
    }
    private void operator() {
        AutomationAuthorization.operator();
    }
    private boolean canOperate() {
        return AutomationAuthorization.operates();
    }
    private boolean canRead() { return AutomationAuthorization.reads(); }
    private void reader() { AutomationAuthorization.reader(); }
    private String principal() { return TenantContext.requireCurrent().userId(); }
    private Receipt receipt(AutomationRun run) { return new Receipt(run.state.name(), run.revision, run.state == AutomationRun.State.QUIESCING); }
}

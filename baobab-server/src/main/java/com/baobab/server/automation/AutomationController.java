package com.baobab.server.automation;

import com.baobab.core.Baobab;
import com.baobab.core.automation.*;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.TenantContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping(value = "/api/automation", headers = "X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class AutomationController extends AutomationEndpoint {
    private final AutomationEngine engine;
    private final JdbcAutomationStore store;
    private final ObjectProvider<AutomationDefinition> definitions;
    private final ObjectProvider<AutomationWorkerGrant> grants;
    private AutomationCatalog catalog;
    @Autowired(required=false)
    void catalog(AutomationCatalog value) { catalog = value; }
    private AutomationBots bots;
    @Autowired(required=false)
    void bots(AutomationBots value) { bots = value; }
    private List<AutomationDefinition> registeredDefinitions() { return catalog == null ? definitions.orderedStream().toList() : catalog.definitions(); }
    private final ObjectMapper mapper;
    public AutomationController(AutomationEngine engine, JdbcAutomationStore store, ObjectProvider<AutomationDefinition> definitions,
            ObjectProvider<AutomationWorkerGrant> grants, ObjectMapper mapper) {
        this.engine = engine; this.store = store; this.definitions = definitions; this.grants = grants; this.mapper = mapper;
    }
    /** {@code reference} is the document's name or id; {@code parentRun} links a sub-process or batch item to its run. */
    public record Submission(String workflow, String version, String instanceKey, Map<String, Object> input,
                             String referenceType, String reference, String parentRun) {
        public Submission(String workflow, String version, String instanceKey, Map<String, Object> input) {
            this(workflow, version, instanceKey, input, null, null, null);
        }
    }
    public record Claim(String implementation, String incarnation, int leaseSeconds, Set<String> environment) {
        public Claim(String implementation, String incarnation, int leaseSeconds) { this(implementation, incarnation, leaseSeconds, Set.of()); }
        public Claim { environment = environment == null ? Set.of() : Set.copyOf(environment); }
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
    /** An external bot as written in its rpa.json: each step names an implementation key, not a pinned id. */
    public record DescriptorRegistration(Map<String, Object> descriptor, String principal, String runtime) {}
    private static final Pattern STEP_KEY = Pattern.compile("[a-zA-Z0-9_.-]{1,80}");

    /** Publishes an external bot from its descriptor, deriving each step's id as name.step@version like the SDKs do. */
    @SuppressWarnings("unchecked")
    @PostMapping("/external/descriptors") public AutomationCatalog.Registration registerDescriptor(@RequestBody DescriptorRegistration body) {
        operator();
        if (catalog == null) throw new IllegalStateException("External workflow registration is unavailable");
        if (body == null || body.descriptor() == null) throw new AutomationValidationException("INVALID_DESCRIPTOR", "A bot descriptor is required");
        var descriptor = new LinkedHashMap<String, Object>(body.descriptor());
        if (!(descriptor.get("name") instanceof String name) || !(descriptor.get("version") instanceof String version)
                || !(descriptor.get("nodes") instanceof Map<?, ?> nodes) || nodes.isEmpty())
            throw new AutomationValidationException("INVALID_DESCRIPTOR", "A descriptor needs a name, a version and steps");
        var pinned = new LinkedHashMap<String, Object>();
        for (var entry : nodes.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> node) || !(node.get("implementation") instanceof String step) || !STEP_KEY.matcher(step).matches())
                throw new AutomationValidationException("INVALID_STEP", "Each step needs an implementation key of letters, digits, '.', '_' or '-'");
            var copy = new LinkedHashMap<String, Object>((Map<String, Object>) node);
            copy.put("implementation", name + "." + step + "@" + version);
            pinned.put(String.valueOf(entry.getKey()), copy);
        }
        descriptor.put("nodes", pinned);
        AutomationDefinition definition;
        try {
            definition = mapper.convertValue(descriptor, AutomationDefinition.class);
        } catch (IllegalArgumentException | JacksonException invalid) {
            throw new AutomationValidationException("INVALID_DESCRIPTOR", "The descriptor is not a valid workflow: check its start, steps, outcomes and ends");
        }
        return catalog.register(new AutomationCatalog.Registration(definition, body.principal(), body.runtime()), engine);
    }
    public record DataUpdate(long expectedRevision, Map<String,Object> data) {}
    @PostMapping("/runs/{id}/data") public AutomationRun updateData(@PathVariable String id, @RequestBody DataUpdate body) {
        operator(); return engine.updateData(id, body.expectedRevision(), body.data());
    }
    public record Summary(String id, String workflow, String version, String state, String control, String node, String reason, String createdAt, String updatedAt, long revision, long pendingDeliveries, String instanceKey,
                          String referenceType, String referenceId, String parentRun) {}
    public List<Summary> list(int limit, int offset) { return list(limit,offset,null,null); }
    public List<Summary> list(int limit, int offset, String state, String workflow) {
        return list(limit, offset, state, workflow, null, null, null);
    }
    /** Runs newest first. A reference is given by document name or id and needs read access to that document. */
    @GetMapping("/runs")
    public List<Summary> list(@RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required=false) String state, @RequestParam(required=false) String workflow,
            @RequestParam(required=false) String referenceType, @RequestParam(required=false) String reference,
            @RequestParam(required=false) String parentRun) {
        reader();
        var filters = new LinkedHashMap<String, String>();
        if (state != null && !state.isBlank()) filters.put("state", state);
        if (workflow != null && !workflow.isBlank()) filters.put("workflow", workflow);
        if (parentRun != null && !parentRun.isBlank()) filters.put("parent_run", parentRun);
        if (referenceType != null && !referenceType.isBlank()) {
            if (reference == null || reference.isBlank()) throw new IllegalArgumentException("A reference needs both a document type and a document name");
            var document = Baobab.get(referenceType, reference)
                .orElseThrow(() -> new BaobabNotFoundException(referenceType, reference));
            filters.put("reference_type", referenceType);
            filters.put("reference_id", String.valueOf(document.getId()));
        }
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page");
        var runs = store.find(TenantContext.requireTenantId(), filters, limit, offset);
        var pending = store.pendingDeliveries(runs.stream().map(r -> r.id).toList());
        return runs.stream().map(r -> new Summary(r.id, r.definition.name(), r.definition.version(), r.state.name(), r.control.name(), r.node, r.reason,
            r.createdAt, r.updatedAt, r.revision, pending.getOrDefault(r.id, 0L), r.instanceKey, r.referenceType, r.referenceId, r.parentRun)).toList();
    }
    /** Starts a bot by name; without a version, its latest. */
    @PostMapping("/runs") public AutomationRun submit(@RequestBody Submission body) {
        var definition = resolve(body.workflow(), body.version());
        var origin = AutomationStartAuthorization.authorize(definition, body.parentRun(), body.referenceType(), body.reference());
        definition.nodes().values().stream().map(AutomationDefinition.Node::resource).filter(Objects::nonNull).distinct().forEach(store::registerResource);
        return engine.submit(definition, body.instanceKey(), body.input(), origin);
    }

    /** Bots to choose from: any part of the name, title, description or owning app, and the documents they work on. */
    @GetMapping("/bots") public List<AutomationBots.Bot> bots(@RequestParam(required = false) String search,
                                                              @RequestParam(required = false) String document) {
        reader();
        if (bots == null) throw new IllegalStateException("Bot search is unavailable");
        return bots.search(search, document);
    }

    private AutomationDefinition resolve(String name, String version) {
        if (bots != null) return bots.resolve(name, version);
        var matches = registeredDefinitions().stream().filter(d -> d.name().equals(name) && d.version().equals(version)).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("Exactly one registered definition required");
        return matches.get(0);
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
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("assignment", assignment); response.put("input", run.input); response.put("checkpoint", run.checkpoint);
        response.put("outputs", run.outputs);
        response.put("data", run.data);
        var metadata = new LinkedHashMap<String, Object>(Map.of("runId", id, "tenant", run.tenant, "actor", run.actor));
        if (run.referenceType != null) { metadata.put("referenceType", run.referenceType); metadata.put("referenceId", run.referenceId); }
        if (run.parentRun != null) metadata.put("parentRun", run.parentRun);
        response.put("metadata", metadata);
        response.put("resource", run.resource);
        response.put("resourceProvider", run.resourceProvider==null?run.resource:run.resourceProvider);
        response.put("runId", id);
        return response;
    }
    @PostMapping("/claims") public Map<String, Object> next(@RequestBody Claim body) {
        worker(body.implementation());
        // Indexed by implementation, so another bot's backlog never hides this worker's work.
        for (var id : store.claimable(TenantContext.requireTenantId(), body.implementation(), 20)) {
            try { return claim(id, body); } catch (IllegalStateException unavailable) { /* Claimed by another worker, or not eligible. */ }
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

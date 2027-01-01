package com.baobab.server.automation;

import com.baobab.core.automation.AutomationEngine;
import com.baobab.core.automation.AutomationRun;
import com.baobab.core.automation.AutomationValidationException;
import com.baobab.core.automation.AutomationWorkerGrant;
import com.baobab.core.automation.JdbcAutomationStore;
import com.baobab.core.automation.StepResult;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.security.TenantContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The worker protocol: how a bot's worker, in any language and with any tool, takes work and reports back. Two
 * endpoints:
 *
 * <ol>
 *   <li>{@code POST /api/automation/work} takes the next step the worker serves ({@code implementation}), or a given
 *       run's ({@code runId}). It also records that the worker is alive when it sends {@code label} and
 *       {@code implementations}. The answer holds the {@code assignment}, the run's input, checkpoint, earlier steps'
 *       outputs and data, the resource to hold (a login that allows one session, for example), and metadata; or
 *       nothing when there is no work.</li>
 *   <li>{@code POST /api/automation/work/{assignment}} reports on that assignment. {@code type} is {@code heartbeat}
 *       (keep the lease; the answer says whether an operator asked to pause or stop), {@code checkpoint} (save progress
 *       so a retry resumes there), {@code result} (the step's outcome), {@code release} (the resource was cleaned up),
 *       {@code file} (attach one of the worker's own private files) or {@code exception} (write an Exception Log).</li>
 * </ol>
 *
 * <p>Every report carries the worker's {@code incarnation} (one per worker process), and results, checkpoints and
 * evidence carry a {@code messageId}, so a report sent twice counts once. The worker signs in as its own Baobab user
 * and may only take steps an {@link AutomationWorkerGrant} gives that user.</p>
 */
@RestController
@RequestMapping(value = "/api/automation/work", headers = "X-Baobab-Automation-Protocol=experimental-1")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class AutomationWorkController extends AutomationEndpoint {
    public static final Set<String> TYPES = Set.of("heartbeat", "checkpoint", "result", "release", "file", "exception");
    private final AutomationEngine engine;
    private final JdbcAutomationStore store;
    private final ObjectProvider<AutomationWorkerGrant> grants;
    private final AutomationMonitoring monitoring;
    private final AutomationEvidence evidence;
    private AutomationCatalog catalog;

    @Autowired(required = false)
    void catalog(AutomationCatalog value) { catalog = value; }

    public AutomationWorkController(AutomationEngine engine, JdbcAutomationStore store, ObjectProvider<AutomationWorkerGrant> grants,
            AutomationMonitoring monitoring, AutomationEvidence evidence) {
        this.engine = engine; this.store = store; this.grants = grants; this.monitoring = monitoring; this.evidence = evidence;
    }

    /** A request for work. {@code environment} lists what this worker offers (such as a browser profile) for steps that need it. */
    public record Take(String implementation, String runId, String incarnation, int leaseSeconds, Set<String> environment,
                       String label, Set<String> implementations) {
        public Take { environment = environment == null ? Set.of() : Set.copyOf(environment); }
    }

    /** A report on an assignment; which fields count depends on {@code type} (see the class description). */
    public record Report(String type, String incarnation, String messageId, Long sequence, Map<String, Object> checkpoint,
                         StepResult result, Integer leaseSeconds, Boolean cleaned,
                         String title, String fileId, String message, String exceptionClass, String stackTrace) {}

    /** What the run looks like after a report; {@code cleanupRequired} asks the worker to release its resource. */
    public record Receipt(String state, long revision, boolean cleanupRequired, String control, String expiresAt) {}

    @PostMapping public Map<String, Object> take(@RequestBody Take body) {
        if (body.implementations() != null && !body.implementations().isEmpty())
            monitoring.presence(new AutomationMonitoring.Presence(body.incarnation(), body.label(), body.implementations()));
        if (body.implementation() == null) return Map.of();
        AutomationAuthorization.worker(grants, catalog, body.implementation());
        if (body.runId() != null) return claim(body.runId(), body);
        // Indexed by implementation, so another bot's backlog never hides this worker's work.
        for (var id : store.claimable(TenantContext.requireTenantId(), body.implementation(), 20)) {
            try { return claim(id, body); } catch (IllegalStateException unavailable) { /* Taken by another worker, or not eligible. */ }
        }
        return Map.of();
    }

    @PostMapping("/{assignment}") public Object report(@PathVariable String assignment, @RequestBody Report body) {
        String type = body == null || body.type() == null ? "" : body.type();
        if (!TYPES.contains(type))
            throw new AutomationValidationException("INVALID_REPORT", "type is one of " + String.join(", ", TYPES.stream().sorted().toList()));
        String id = store.runOfAssignment(TenantContext.requireTenantId(), assignment)
                .orElseThrow(() -> new BaobabNotFoundException("Assignment", assignment));
        AutomationAuthorization.assigned(engine, grants, catalog, id, assignment);
        String worker = TenantContext.requireCurrent().userId();
        return switch (type) {
            case "heartbeat" -> receipt(engine.heartbeat(id, assignment, worker, body.incarnation(), body.leaseSeconds() == null ? 300 : body.leaseSeconds()));
            case "checkpoint" -> receipt(engine.checkpoint(id, assignment, worker, body.incarnation(), body.messageId(),
                    body.sequence() == null ? 0 : body.sequence(), body.checkpoint()));
            case "result" -> receipt(engine.result(id, assignment, worker, body.incarnation(), body.messageId(), body.result()));
            case "release" -> receipt(engine.release(id, assignment, worker, body.incarnation(), Boolean.TRUE.equals(body.cleaned())));
            default -> evidence.append(id, new AutomationEvidence.EvidenceRequest(assignment, body.incarnation(), body.messageId(),
                    body.title(), body.fileId(), body.message(), body.exceptionClass(), body.stackTrace()), type);
        };
    }

    private Map<String, Object> claim(String id, Take body) {
        var assignment = engine.claim(id, TenantContext.requireCurrent().userId(), body.incarnation(), body.implementation(),
                body.leaseSeconds(), body.environment());
        var run = engine.get(id);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("runId", id);
        response.put("assignment", assignment);
        response.put("input", run.input);
        response.put("checkpoint", run.checkpoint);
        response.put("outputs", run.outputs);
        response.put("data", run.data);
        var metadata = new LinkedHashMap<String, Object>(Map.of("runId", id, "tenant", run.tenant, "actor", run.actor));
        if (run.referenceType != null) { metadata.put("referenceType", run.referenceType); metadata.put("referenceId", run.referenceId); }
        if (run.parentRun != null) metadata.put("parentRun", run.parentRun);
        response.put("metadata", metadata);
        response.put("resource", run.resource);
        response.put("resourceProvider", run.resourceProvider == null ? run.resource : run.resourceProvider);
        return response;
    }

    private static Receipt receipt(AutomationRun run) {
        return new Receipt(run.state.name(), run.revision, run.state == AutomationRun.State.QUIESCING, run.control.name(),
                run.active == null ? null : run.active.expiresAt());
    }
}

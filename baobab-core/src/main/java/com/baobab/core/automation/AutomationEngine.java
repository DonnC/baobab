package com.baobab.core.automation;

import com.baobab.core.security.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static com.baobab.core.automation.AutomationRun.*;

/** Durable sequential engine. Authorization belongs to its entry point; every operation is tenant scoped. */
public final class AutomationEngine {
    private final JdbcAutomationStore store;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Map<String, String> artifactDigests = new java.util.concurrent.ConcurrentHashMap<>();
    public AutomationEngine(JdbcAutomationStore store, ObjectMapper mapper, Clock clock) {
        this.store = store; this.mapper = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS); this.clock = clock;
    }

    public AutomationRun submit(AutomationDefinition definition, String instanceKey, Map<String, Object> input) {
        if (instanceKey == null || instanceKey.isBlank() || instanceKey.length() > 200) throw new IllegalArgumentException("Invalid instance key");
        if (definition == null) throw new IllegalArgumentException("Definition required");
        input = input == null ? Map.of() : input;
        var execution = TenantContext.requireCurrent();
        AutomationRun run = new AutomationRun();
        run.id = id(); run.tenant = execution.tenantId(); run.actor = execution.userId();
        run.definition = definition; run.instanceKey = instanceKey;
        store.pinDefinition(definition.name(), definition.version(), digest(definition));
        Map<String,Object> supplied=input;
        definition.nodes().values().stream().map(node -> com.baobab.rpa.ResourceKeys.resolve(node,supplied)).filter(java.util.Objects::nonNull).distinct().forEach(store::registerResource);
        run.createdAt = clock.instant().toString(); run.updatedAt = run.createdAt;
        run.input = mapper.convertValue(input, new com.fasterxml.jackson.core.type.TypeReference<>() {});
        run.submissionDigest = digest(Map.of("definition", definition, "input", input));
        run.node = definition.start(); nextVisit(run);
        record(run, "accepted", instanceKey);
        return store.insert(instanceKey, run);
    }
    public AutomationRun get(String id) { return store.get(TenantContext.requireTenantId(), id); }
    public void registerDefinition(AutomationDefinition definition) {
        store.pinDefinition(definition.name(), definition.version(), digest(definition));
    }
    public AutomationRun updateData(String id, long expectedRevision, Map<String, Object> data) {
        if (data == null) throw new AutomationValidationException("INVALID_DATA", "Data container is required");
        try {
            if (mapper.writeValueAsBytes(data).length > 65536)
                throw new AutomationValidationException("DATA_TOO_LARGE", "Run data exceeds 64 KiB");
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new AutomationValidationException("INVALID_DATA", "Data must be JSON serializable");
        }
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            if (run.revision != expectedRevision || run.active != null || run.resource != null
                    || !java.util.Set.of(State.PAUSED, State.WAITING, State.BLOCKED).contains(run.state))
                throw new IllegalStateException("Run data changed or execution is not at a safe boundary");
            run.data = mapper.convertValue(data, new com.fasterxml.jackson.core.type.TypeReference<>() {});
            record(run, "data_updated", Integer.toString(data.size()));
        });
    }
    public void requireRetainedNativeImplementations(java.util.Set<String> available) { store.requireRetainedNativeImplementations(available); }
    public AutomationRun retryDelivery(String id, String delivery, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Delivery recovery evidence required");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            for (int i = 0; i < run.deliveries.size(); i++) {
                var d = run.deliveries.get(i);
                if (d.id().equals(delivery) && d.state().equals("FAILED")) {
                    run.deliveries.set(i, new Delivery(d.id(), d.destination(), d.payload(), "PENDING", 0, null, null, null));
                    record(run, "delivery_repaired", evidence); return;
                }
            }
            throw new IllegalStateException("No failed delivery to repair");
        });
    }
    public void pinImplementation(String implementation, Class<?> handlerType) {
        String location = handlerType.getProtectionDomain().getCodeSource().getLocation().toString();
        String code = artifactDigests.computeIfAbsent(location, key -> {
            try {
                var sha = MessageDigest.getInstance("SHA-256");
                var path = java.nio.file.Path.of(java.net.URI.create(key));
                if (java.nio.file.Files.isDirectory(path)) {
                    try (var files = java.nio.file.Files.walk(path)) {
                        for (var file : files.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
                            sha.update(path.relativize(file).toString().replace('\\', '/').getBytes(StandardCharsets.UTF_8));
                            sha.update(java.nio.file.Files.readAllBytes(file));
                        }
                    }
                } else sha.update(java.nio.file.Files.readAllBytes(path));
                return HexFormat.of().formatHex(sha.digest());
            } catch (Exception failure) { throw new IllegalStateException("Cannot pin implementation artifact", failure); }
        });
        store.pinDefinition("implementation." + digest(implementation), implementation, code);
    }

    public AutomationRun retryBlocked(String id, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Prerequisite repair evidence required");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            if (run.state != State.BLOCKED || run.control != Control.RUN)
                throw new IllegalStateException("Only a blocked running request can be retried");
            run.reason = null; run.state = State.READY;
            record(run, "prerequisite_repaired", evidence);
        });
    }

    public Assignment claim(String id, String worker, String incarnation, String implementation, int leaseSeconds) {
        return claim(id, worker, incarnation, implementation, leaseSeconds, java.util.Set.of());
    }
    public Assignment claim(String id, String worker, String incarnation, String implementation, int leaseSeconds, java.util.Set<String> environment) {
        if (worker == null || worker.isBlank() || worker.length() > 200 || incarnation == null || incarnation.isBlank()
                || incarnation.length() > 200 || leaseSeconds < 1 || leaseSeconds > 300)
            throw new IllegalArgumentException("Worker identity and lease of 1..300 seconds required");
        var run = store.mutate(TenantContext.requireTenantId(), id, state -> {
            if (state.state != State.READY || state.control != Control.RUN) throw new IllegalStateException("Run is not dispatchable");
            if (state.retryAt != null && Instant.parse(state.retryAt).isAfter(clock.instant())) throw new IllegalStateException("Retry backoff active");
            if (!environment.containsAll(state.definition.nodes().get(state.node).options().requirements())) throw new IllegalStateException("Execution environment incompatible");
            if (state.attempts.size() >= 200) { state.state = State.BLOCKED; state.reason = "ATTEMPT_BUDGET_EXHAUSTED"; return; }
            String required = state.definition.nodes().get(state.node).implementation();
            if (!required.equals(implementation)) throw new IllegalStateException("Implementation does not match pinned node");
            var node=state.definition.nodes().get(state.node);
            String resource = com.baobab.rpa.ResourceKeys.resolve(node,state.input);
            if (state.resourceOwner != null && !Instant.parse(state.resourceOwner.expiresAt()).isAfter(clock.instant()))
                throw new IllegalStateException("Retained resource lease expired; recovery required");
            if (resource != null) { store.reserve(resource, state.id, worker, incarnation); state.resource = resource; state.resourceProvider=node.resource(); }
            state.active = new Assignment(id(), worker, incarnation, implementation, state.operationKey, clock.instant().plusSeconds(leaseSeconds).toString());
            state.checkpointSequence = 0;
            state.reason = null;
            if (state.resource != null) state.resourceOwner = state.active;
            state.attempts.add(state.active); state.state = State.RUNNING;
            record(state, "assigned", state.active.id());
        });
        if (run.active == null) throw new IllegalStateException("Attempt budget exhausted");
        return run.active;
    }

    public AutomationRun result(String id, String assignment, String worker, String incarnation, String message, StepResult result) {
        requireMessage(message);
        if (assignment == null || worker == null || incarnation == null || result == null) throw new IllegalArgumentException("Result and assignment identity required");
        try { return store.mutate(TenantContext.requireTenantId(), id, run -> {
            String signature = digest(Map.of("assignment", assignment, "worker", worker, "incarnation", incarnation, "result", result));
            if (run.receipts.containsKey(message)) {
                if (!run.receipts.get(message).equals(signature)) throw new IllegalStateException("Conflicting result message");
                return;
            }
            ownership(run, assignment, worker, incarnation);
            if (result.status().equals("completed") && !result.output().keySet().containsAll(run.definition.nodes().get(run.node).options().requiredOutput()))
                { resultContractFailure(run); run.rejectedResult = result; }
            run.receipts.put(message, signature);
            if (!result.checkpoint().isEmpty()) run.checkpoint = result.checkpoint();
            if (run.reason != null && run.reason.equals("Output contract invalid")) {
                var invalid = StepResult.failed("OUTPUT_CONTRACT_INVALID", "unknown");
                if (requiresRelease(run, invalid)) { run.pendingResult = invalid; run.state = State.QUIESCING; }
                else apply(run, invalid);
            } else if (requiresRelease(run, result)) { run.pendingResult = result; run.state = State.QUIESCING; }
            else apply(run, result);
            record(run, "result", result.status() + ":" + result.code());
        }); } catch (IllegalStateException rejected) {
            var run = get(id);
            if (run.attempts.stream().anyMatch(a -> a.id().equals(assignment) && a.worker().equals(worker) && a.incarnation().equals(incarnation)))
                store.mutate(run.tenant, run.id, state -> {
                    if (state.lateEvidence.size() < 200) state.lateEvidence.putIfAbsent(message, digest(Map.of("assignment", assignment, "result", result)));
                    if (state.lateResults.size() < 20) state.lateResults.putIfAbsent(message, result);
                });
            throw rejected;
        }
    }

    public AutomationRun heartbeat(String id, String assignment, String worker, String incarnation, int seconds) {
        if (seconds < 1 || seconds > 300) throw new IllegalArgumentException("Invalid lease duration");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            ownership(run, assignment, worker, incarnation);
            var a = run.active;
            run.active = new Assignment(a.id(), a.worker(), a.incarnation(), a.implementation(), a.operationKey(), clock.instant().plusSeconds(seconds).toString());
            if (run.resource != null) run.resourceOwner = run.active;
        });
    }

    public AutomationRun release(String id, String assignment, String worker, String incarnation, boolean cleaned) {
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            String signature = digest(Map.of("worker", worker, "incarnation", incarnation, "cleaned", cleaned));
            if (run.releases.containsKey(assignment)) {
                if (!run.releases.get(assignment).equals(signature)) throw new IllegalStateException("Conflicting resource release");
                return;
            }
            var owner = run.resourceOwner;
            if (owner == null || !owner.id().equals(assignment) || !owner.worker().equals(worker) || !owner.incarnation().equals(incarnation)
                    || !Instant.parse(owner.expiresAt()).isAfter(clock.instant()) || run.state != State.QUIESCING)
                throw new IllegalStateException("No owned resource release pending");
            if (!cleaned) {
                store.quarantine(run.resource, run.id); run.state = State.RECONCILING;
                run.active = null; run.reason = "Resource cleanup unconfirmed";
            } else {
                store.release(run.resource, run.id); run.resource = null; run.resourceOwner = null; run.resourceProvider=null;
                StepResult pending = run.pendingResult; run.pendingResult = null;
                if (pending != null) apply(run, pending);
                else { run.state = State.READY; settleControl(run); }
            }
            run.releases.put(assignment, signature);
            record(run, "resource_release", cleaned ? "confirmed" : "quarantined");
        });
    }

    public AutomationRun confirmResourceCleanup(String id, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Cleanup evidence required");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            if (run.state != State.RECONCILING || run.resource == null) throw new IllegalStateException("No quarantined resource");
            store.confirmCleanup(run.resource, run.id); run.resource = null; run.resourceOwner = null; run.resourceProvider=null;
            record(run, "cleanup_verified", evidence);
            // Business uncertainty is deliberately not resolved by confirming logout.
        });
    }

    private boolean requiresRelease(AutomationRun run, StepResult result) {
        if (run.resource == null) return false;
        String destination = result.code() == null ? null : run.definition.nodes().get(run.node).outcomes().get(result.code());
        return run.control != Control.RUN || !result.status().equals("completed") || destination == null
            || run.definition.ends().contains(destination)
            || !run.resource.equals(com.baobab.rpa.ResourceKeys.resolve(run.definition.nodes().get(destination),run.input))
            || !(run.resourceProvider==null?run.resource:run.resourceProvider).equals(run.definition.nodes().get(destination).resource());
    }

    public AutomationRun control(String id, Control requested) {
        if (requested == null) throw new IllegalArgumentException("Control required");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            if (terminal(run)) throw new IllegalStateException("Terminal runs require a new explicit execution");
            if (run.control == Control.STOP && requested != Control.STOP) throw new IllegalStateException("Stop cannot be cancelled");
            run.control = requested;
            if (run.active == null && run.state != State.RECONCILING) {
                if (run.resource != null && requested != Control.RUN) run.state = State.QUIESCING;
                else settleControl(run);
            }
            record(run, "control", requested.name());
        });
    }

    public AutomationRun event(String id, String eventId, String key) {
        return event(id, eventId, key, null);
    }
    public AutomationRun event(String id, String eventId, String key, String expiresAt) {
        requireMessage(eventId);
        if (key == null || key.isBlank()) throw new IllegalArgumentException("Event key required");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            if (expiresAt != null) Instant.parse(expiresAt);
            if (run.events.containsKey(eventId) && !java.util.Objects.equals(run.eventExpiry.get(eventId), expiresAt)) throw new IllegalStateException("Conflicting event expiry");
            String old = run.events.putIfAbsent(eventId, key);
            if (old != null && !old.equals(key)) throw new IllegalStateException("Conflicting wake event");
            if (expiresAt != null) run.eventExpiry.put(eventId, expiresAt);
            if (!terminal(run)) wakeIfReady(run);
        });
    }
    public AutomationRun wake(String id) {
        return store.mutate(TenantContext.requireTenantId(), id, this::wakeIfReady);
    }

    public AutomationRun deadline(String id, String deadline) {
        if (deadline == null) throw new IllegalArgumentException("Deadline required");
        Instant.parse(deadline);
        return store.mutate(TenantContext.requireTenantId(), id, run -> { run.deadlineAt = deadline; record(run, "deadline", deadline); });
    }

    public AutomationRun checkpoint(String id, String assignment, String worker, String incarnation, String message, long sequence, Map<String, Object> checkpoint) {
        requireMessage(message);
        try { return store.mutate(TenantContext.requireTenantId(), id, run -> {
            String signature = digest(Map.of("assignment", assignment, "sequence", sequence, "checkpoint", checkpoint));
            if (run.checkpointReceipts.containsKey(message)) {
                if (!signature.equals(run.checkpointReceipts.get(message))) throw new IllegalStateException("Conflicting checkpoint");
                return;
            }
            ownership(run, assignment, worker, incarnation);
            if (sequence != run.checkpointSequence + 1 || run.state != State.RUNNING) throw new IllegalStateException("Invalid checkpoint sequence or sealed attempt");
            run.checkpoint = checkpoint; run.checkpointSequence = sequence; run.checkpointReceipts.put(message, signature);
        }); } catch (IllegalStateException rejected) {
            var run = get(id);
            if (run.attempts.stream().anyMatch(a -> a.id().equals(assignment) && a.worker().equals(worker) && a.incarnation().equals(incarnation)))
                store.mutate(run.tenant, run.id, state -> { if (state.lateEvidence.size() < 200) state.lateEvidence.putIfAbsent(message, digest(Map.of("sequence", sequence, "checkpoint", checkpoint))); });
            throw rejected;
        }
    }

    public AutomationRun defer(String id, String reason) {
        return store.mutate(TenantContext.requireTenantId(), id, run -> { if (run.state == State.READY) run.reason = reason; });
    }

    public AutomationRun claimDelivery(String id, String delivery, String owner, int seconds) {
        if (seconds < 1 || seconds > 300) throw new IllegalArgumentException("Invalid delivery lease");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            for (int i = 0; i < run.deliveries.size(); i++) {
                var d = run.deliveries.get(i);
                if (!d.id().equals(delivery)) continue;
                if (d.state().equals("DELIVERED") || d.state().equals("FAILED") || d.leaseUntil() != null && Instant.parse(d.leaseUntil()).isAfter(clock.instant())
                    || d.retryAt() != null && Instant.parse(d.retryAt()).isAfter(clock.instant())) throw new IllegalStateException("Delivery unavailable");
                run.deliveries.set(i, new Delivery(d.id(), d.destination(), d.payload(), "SENDING", d.attempts() + 1, null, owner, clock.instant().plusSeconds(seconds).toString()));
                return;
            }
            throw new IllegalArgumentException("Delivery not found");
        });
    }

    public AutomationRun settleDelivery(String id, String delivery, String owner, boolean success) {
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            for (int i = 0; i < run.deliveries.size(); i++) {
                var d = run.deliveries.get(i);
                if (!d.id().equals(delivery)) continue;
                if (!owner.equals(d.owner()) || !d.state().equals("SENDING") || !Instant.parse(d.leaseUntil()).isAfter(clock.instant())) throw new IllegalStateException("Stale delivery owner");
                run.deliveries.set(i, new Delivery(d.id(), d.destination(), d.payload(), success ? "DELIVERED" : d.attempts() >= 5 ? "FAILED" : "PENDING",
                    d.attempts(), success ? null : clock.instant().plusSeconds(30).toString(), null, null));
                if (success) run.events.putIfAbsent("delivery:" + d.id(), "delivery:" + d.id());
                wakeIfReady(run); record(run, "delivery", d.id() + ":" + (success ? "delivered" : "retry")); return;
            }
            throw new IllegalArgumentException("Delivery not found");
        });
    }

    public AutomationRun expire(String id) {
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            var owner = run.active != null ? run.active : run.resourceOwner;
            if (owner != null && !Instant.parse(owner.expiresAt()).isAfter(clock.instant())) {
                if (run.resource != null) store.quarantine(run.resource, run.id);
                run.state = State.RECONCILING; run.reason = "Assignment expired; effect unknown";
                run.active = null; record(run, "outcome_unknown", "lease_expired");
            }
        });
    }

    public AutomationRun reconcile(String id, boolean effectConfirmed, StepResult verified, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Reconciliation evidence required");
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            if (run.state != State.RECONCILING) throw new IllegalStateException("Run is not reconciling");
            if (run.resource != null) throw new IllegalStateException("Resource quarantine must be resolved before business reconciliation");
            if (effectConfirmed) {
                if (verified == null || !verified.status().equals("completed") || !run.definition.nodes().get(run.node).outcomes().containsKey(verified.code()))
                    throw new IllegalArgumentException("Verified declared business outcome required");
                if (!verified.output().keySet().containsAll(run.definition.nodes().get(run.node).options().requiredOutput()))
                    throw new IllegalArgumentException("Verified output must satisfy the declared output contract");
                var settled = verified;
                if (run.pendingResult != null && run.pendingResult.status().equals("completed") && verified.code().equals(run.pendingResult.code()) && verified.intents().isEmpty())
                    settled = new StepResult(verified.status(), verified.code(), verified.output(), verified.eventKey(), verified.wakeAt(), verified.effect(), verified.checkpoint(), run.pendingResult.intents());
                apply(run, settled);
            } else { run.state = State.READY; run.reason = null; settleControl(run); }
            record(run, "reconciled", evidence);
        });
    }

    private void apply(AutomationRun run, StepResult result) {
        run.active = null;
        run.pendingResult = null;
        if (result.effect().equals("unknown") || result.status().equals("outcome_unknown")) {
            run.state = State.RECONCILING; run.reason = "OUTPUT_CONTRACT_INVALID".equals(result.code()) ? "Output contract invalid; external effect requires review" : "External effect unknown"; return;
        }
        switch (result.status()) {
            case "completed" -> {
                String destination = run.definition.nodes().get(run.node).outcomes().get(result.code());
                if (destination == null) { run.rejectedResult = result; run.state = State.RECONCILING; run.reason = "Undeclared outcome: " + result.code(); return; }
                record(run, "output", run.node + ":" + result.code());
                for (var intent : result.intents()) {
                    String deliveryId = run.operationKey + ":" + intent.key();
                    if (run.deliveries.stream().noneMatch(d -> d.id().equals(deliveryId))) run.deliveries.add(new Delivery(deliveryId, intent.destination(), intent.payload(), "PENDING", 0, null, null, null));
                }
                run.outputs.put(run.node, result.output());
                run.node = destination;
                run.reason = null;
                run.state = run.definition.ends().contains(destination) ? State.COMPLETED : State.READY;
                if (run.state == State.READY) nextVisit(run);
            }
            case "waiting" -> {
                run.waitKey = result.eventKey(); run.wakeAt = result.wakeAt(); run.state = State.WAITING;
                wakeIfReady(run);
            }
            case "failed" -> {
                run.reason = result.code();
                var options = run.definition.nodes().get(run.node).options();
                if (result.effect().equals("none") && result.code().equals("TRANSIENT") && run.visitRetries < options.retries()) {
                    run.visitRetries++; run.retryAt = clock.instant().plusSeconds(options.retryDelaySeconds()).toString(); run.state = State.READY;
                } else run.state = result.effect().equals("confirmed") ? State.RECONCILING : State.BLOCKED;
            }
            default -> throw new IllegalArgumentException("Unsupported result");
        }
        settleControl(run);
    }
    private void settleControl(AutomationRun run) {
        if (run.state == State.RECONCILING) return;
        if (run.control == Control.STOP) run.state = State.STOPPED;
        else if (run.control == Control.PAUSE && run.state != State.COMPLETED) {
            if (run.state != State.PAUSED) run.resumeState = run.state;
            run.state = State.PAUSED;
        } else if (run.state == State.PAUSED) {
            boolean blocked = run.resumeState == State.BLOCKED || run.resumeState == null && run.reason != null;
            run.state = blocked ? State.BLOCKED : run.waitKey != null || run.wakeAt != null ? State.WAITING : State.READY;
            run.resumeState = null;
        }
        if (run.control == Control.RUN && run.state == State.WAITING) wakeIfReady(run);
    }
    private void wakeIfReady(AutomationRun run) {
        if (run.state != State.WAITING && run.state != State.PAUSED) return;
        if (run.deadlineAt != null && !Instant.parse(run.deadlineAt).isAfter(clock.instant())) {
            run.reason = "WAIT_DEADLINE_EXPIRED"; run.waitKey = null; run.wakeAt = null;
            run.resumeState = State.BLOCKED;
            run.state = run.control == Control.PAUSE ? State.PAUSED : State.BLOCKED;
            return;
        }
        boolean ready = run.wakeAt != null && !Instant.parse(run.wakeAt).isAfter(clock.instant());
        if (run.waitKey != null) for (var entry : run.events.entrySet()) {
            if (entry.getValue().equals(run.waitKey) && !run.consumedEvents.contains(entry.getKey())
                && (run.eventExpiry.get(entry.getKey()) == null || Instant.parse(run.eventExpiry.get(entry.getKey())).isAfter(clock.instant()))) {
                run.consumedEvents.add(entry.getKey()); ready = true; break;
            }
        }
        if (ready) {
            run.waitKey = null; run.wakeAt = null;
            if (run.control == Control.RUN) run.state = State.READY;
        }
    }
    private void ownership(AutomationRun run, String assignment, String worker, String incarnation) {
        var a = run.active;
        if (a == null || !a.id().equals(assignment) || !a.worker().equals(worker) || !a.incarnation().equals(incarnation)
                || !Instant.parse(a.expiresAt()).isAfter(clock.instant())) throw new IllegalStateException("Stale or foreign assignment");
    }
    private void nextVisit(AutomationRun run) { run.visitId = id(); run.operationKey = run.id + ":" + run.visitId; run.visitRetries = 0; run.retryAt = null; run.checkpointSequence = 0; run.deadlineAt = null; }
    private void resultContractFailure(AutomationRun run) { run.reason = "Output contract invalid"; }
    private void record(AutomationRun run, String type, String detail) {
        run.history.add(Map.of("type", type, "detail", detail, "at", clock.instant().toString(), "actor", TenantContext.requireCurrent().userId()));
    }
    private boolean terminal(AutomationRun run) { return run.state == State.COMPLETED || run.state == State.FAILED || run.state == State.STOPPED; }
    private void requireMessage(String value) { if (value == null || value.isBlank() || value.length() > 200) throw new IllegalArgumentException("Invalid message identity"); }
    private static String id() { return UUID.randomUUID().toString(); }
    private String digest(Object object) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsString(object).getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalArgumentException("Invalid automation JSON", e); }
    }
}

package com.baobab.core.automation;

import com.baobab.core.security.TenantContext;
import com.baobab.rpa.ResourceKeys;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.baobab.core.automation.AutomationRun.Assignment;
import static com.baobab.core.automation.AutomationRun.Control;
import static com.baobab.core.automation.AutomationRun.Delivery;
import static com.baobab.core.automation.AutomationRun.State;

/**
 * The durable sequential automation engine. Every command is one short transaction on one run, scoped to the
 * current tenant. Authorization belongs to the entry point that calls it.
 *
 * <p>Rules that hold everywhere:
 * <ul>
 *   <li>A worker acts only under the assignment it was given; a stale or foreign assignment changes nothing.</li>
 *   <li>A repeated message returns the first outcome; a different message with the same id is refused.</li>
 *   <li>When an external effect may have happened but cannot be proved, the run waits for reconciliation and
 *       is never retried blindly.</li>
 *   <li>Pause and stop take effect at safe boundaries; stop wins over pause.</li>
 * </ul>
 */
public final class AutomationEngine {
    private static final int ATTEMPT_BUDGET = 200;
    private static final int MAX_LEASE_SECONDS = 300;
    private static final int MAX_DATA_BYTES = 65_536;
    private static final int LATE_EVIDENCE_LIMIT = 200;
    private static final int LATE_RESULT_LIMIT = 20;
    private static final int DELIVERY_ATTEMPTS = 5;
    private static final long DELIVERY_RETRY_SECONDS = 30;
    private static final String OUTPUT_CONTRACT_INVALID = "Output contract invalid";

    private final JdbcAutomationStore store;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Map<String, String> artifactDigests = new ConcurrentHashMap<>();

    public AutomationEngine(JdbcAutomationStore store, ObjectMapper mapper, Clock clock) {
        this.store = store;
        this.mapper = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.clock = clock;
    }

    // ---------------------------------------------------------------- submission

    public AutomationRun submit(AutomationDefinition definition, String instanceKey, Map<String, Object> input) {
        return submit(definition, instanceKey, input, RunOrigin.NONE);
    }

    /**
     * Accepts a run for a business key. The same key with equivalent input returns the existing run; different
     * input for the same key is refused. A failed run is never restarted implicitly.
     */
    public AutomationRun submit(AutomationDefinition definition, String instanceKey, Map<String, Object> input, RunOrigin origin) {
        if (instanceKey == null || instanceKey.isBlank() || instanceKey.length() > 200) throw new IllegalArgumentException("Invalid instance key");
        if (definition == null) throw new IllegalArgumentException("Definition required");
        Map<String, Object> supplied = input == null ? Map.of() : input;
        origin = origin == null ? RunOrigin.NONE : origin;
        var execution = TenantContext.requireCurrent();

        AutomationRun run = new AutomationRun();
        run.id = newId();
        run.tenant = execution.tenantId();
        run.actor = execution.userId();
        run.definition = definition;
        run.instanceKey = instanceKey;
        if (origin.parentRun() != null) {
            AutomationRun parent = store.get(run.tenant, origin.parentRun()); // Same tenant only.
            run.parentRun = parent.id;
            run.rootRun = parent.rootRun == null ? parent.id : parent.rootRun;
        }
        run.referenceType = origin.referenceType();
        run.referenceId = origin.referenceId();

        store.pinDefinition(definition, digest(definition));
        definition.nodes().values().stream().map(node -> ResourceKeys.resolve(node, supplied))
                .filter(Objects::nonNull).distinct().forEach(store::registerResource);
        run.createdAt = now().toString();
        run.updatedAt = run.createdAt;
        run.input = mapper.convertValue(supplied, new TypeReference<>() {});
        run.submissionDigest = digest(Map.of("definition", definition, "input", supplied));
        run.node = definition.start();
        startVisit(run);
        record(run, "accepted", instanceKey);
        return store.insert(instanceKey, run);
    }

    public AutomationRun get(String id) { return store.get(TenantContext.requireTenantId(), id); }

    /** Publishes a definition without starting it, for external registration. */
    public void registerDefinition(AutomationDefinition definition) { store.pinDefinition(definition, digest(definition)); }

    /** Pins the code digest of a native step, so a changed implementation cannot silently replace a pinned one. */
    public void pinImplementation(String implementation, Class<?> handlerType) {
        String location = handlerType.getProtectionDomain().getCodeSource().getLocation().toString();
        String code = artifactDigests.computeIfAbsent(location, AutomationEngine::artifactDigest);
        store.pinImplementation("implementation." + digest(implementation), implementation, code);
    }

    public void requireRetainedNativeImplementations(Set<String> available) { store.requireRetainedNativeImplementations(available); }

    // ------------------------------------------------------------ worker protocol

    public Assignment claim(String id, String worker, String incarnation, String implementation, int leaseSeconds) {
        return claim(id, worker, incarnation, implementation, leaseSeconds, Set.of());
    }

    /** Grants one worker incarnation the run's current step, reserving its exclusive resource if it has one. */
    public Assignment claim(String id, String worker, String incarnation, String implementation, int leaseSeconds, Set<String> environment) {
        if (invalidIdentity(worker) || invalidIdentity(incarnation) || leaseSeconds < 1 || leaseSeconds > MAX_LEASE_SECONDS)
            throw new IllegalArgumentException("Worker identity and lease of 1..300 seconds required");
        var run = mutate(id, state -> {
            if (state.state != State.READY || state.control != Control.RUN) throw new IllegalStateException("Run is not dispatchable");
            if (state.retryAt != null && Instant.parse(state.retryAt).isAfter(now())) throw new IllegalStateException("Retry backoff active");
            var node = state.definition.nodes().get(state.node);
            if (!environment.containsAll(node.options().requirements())) throw new IllegalStateException("Execution environment incompatible");
            if (state.attempts.size() >= ATTEMPT_BUDGET) {
                state.state = State.BLOCKED;
                state.reason = "ATTEMPT_BUDGET_EXHAUSTED";
                return;
            }
            if (!node.implementation().equals(implementation)) throw new IllegalStateException("Implementation does not match pinned node");
            if (state.resourceOwner != null && !Instant.parse(state.resourceOwner.expiresAt()).isAfter(now()))
                throw new IllegalStateException("Retained resource lease expired; recovery required");
            String resource = ResourceKeys.resolve(node, state.input);
            if (resource != null) {
                store.reserve(resource, state.id, worker, incarnation);
                state.resource = resource;
                state.resourceProvider = node.resource();
            }
            state.active = new Assignment(newId(), worker, incarnation, implementation, state.operationKey, now().plusSeconds(leaseSeconds).toString());
            state.checkpointSequence = 0;
            state.reason = null;
            if (state.resource != null) state.resourceOwner = state.active;
            state.attempts.add(state.active);
            state.state = State.RUNNING;
            record(state, "assigned", state.active.id());
        });
        if (run.active == null) throw new IllegalStateException("Attempt budget exhausted");
        return run.active;
    }

    /** Renews the assignment and any retained resource; the reply tells the worker about pause or stop. */
    public AutomationRun heartbeat(String id, String assignment, String worker, String incarnation, int seconds) {
        if (seconds < 1 || seconds > MAX_LEASE_SECONDS) throw new IllegalArgumentException("Invalid lease duration");
        return mutate(id, run -> {
            requireOwnership(run, assignment, worker, incarnation);
            var a = run.active;
            run.active = new Assignment(a.id(), a.worker(), a.incarnation(), a.implementation(), a.operationKey(), now().plusSeconds(seconds).toString());
            if (run.resource != null) run.resourceOwner = run.active;
        });
    }

    /** Commits a recovery point for the current attempt. Sequences must increase by one. */
    public AutomationRun checkpoint(String id, String assignment, String worker, String incarnation, String message, long sequence,
                                    Map<String, Object> checkpoint) {
        requireMessage(message);
        String signature = digest(Map.of("assignment", assignment, "sequence", sequence, "checkpoint", checkpoint));
        try {
            return mutate(id, run -> {
                if (repeated(run, "checkpoint", message, signature, "Conflicting checkpoint")) return;
                requireOwnership(run, assignment, worker, incarnation);
                if (sequence != run.checkpointSequence + 1 || run.state != State.RUNNING)
                    throw new IllegalStateException("Invalid checkpoint sequence or sealed attempt");
                run.checkpoint = checkpoint;
                run.checkpointSequence = sequence;
                store.saveReceipt(run.id, "checkpoint", message, signature);
            });
        } catch (IllegalStateException rejected) {
            keepLateEvidence(id, assignment, worker, incarnation, message, digest(Map.of("sequence", sequence, "checkpoint", checkpoint)), null);
            throw rejected;
        }
    }

    /** Accepts a step's result from its current assignment and moves the run on. */
    public AutomationRun result(String id, String assignment, String worker, String incarnation, String message, StepResult result) {
        requireMessage(message);
        if (assignment == null || worker == null || incarnation == null || result == null)
            throw new IllegalArgumentException("Result and assignment identity required");
        String signature = digest(Map.of("assignment", assignment, "worker", worker, "incarnation", incarnation, "result", result));
        try {
            return mutate(id, run -> {
                if (repeated(run, "result", message, signature, "Conflicting result message")) return;
                requireOwnership(run, assignment, worker, incarnation);
                var node = run.definition.nodes().get(run.node);
                if (result.status().equals("completed") && !result.output().keySet().containsAll(node.options().requiredOutput())) {
                    run.reason = OUTPUT_CONTRACT_INVALID;
                    run.rejectedResult = result;
                }
                store.saveReceipt(run.id, "result", message, signature);
                if (!result.checkpoint().isEmpty()) run.checkpoint = result.checkpoint();
                // Output that breaks the contract after a possible write proves nothing about the write.
                StepResult effective = OUTPUT_CONTRACT_INVALID.equals(run.reason) ? StepResult.failed("OUTPUT_CONTRACT_INVALID", "unknown") : result;
                if (requiresRelease(run, effective)) {
                    run.pendingResult = effective;
                    run.state = State.QUIESCING;
                } else {
                    apply(run, effective);
                }
                record(run, "result", result.status() + ":" + result.code());
            });
        } catch (IllegalStateException rejected) {
            keepLateEvidence(id, assignment, worker, incarnation, message, digest(Map.of("assignment", assignment, "result", result)), result);
            throw rejected;
        }
    }

    /** Settles a retained resource after a step. Unconfirmed cleanup quarantines it until someone verifies it. */
    public AutomationRun release(String id, String assignment, String worker, String incarnation, boolean cleaned) {
        String signature = digest(Map.of("worker", worker, "incarnation", incarnation, "cleaned", cleaned));
        return mutate(id, run -> {
            if (repeated(run, "release", assignment, signature, "Conflicting resource release")) return;
            var owner = run.resourceOwner;
            if (owner == null || !owner.id().equals(assignment) || !owner.worker().equals(worker) || !owner.incarnation().equals(incarnation)
                    || !Instant.parse(owner.expiresAt()).isAfter(now()) || run.state != State.QUIESCING)
                throw new IllegalStateException("No owned resource release pending");
            if (!cleaned) {
                store.quarantine(run.resource, run.id);
                run.state = State.RECONCILING;
                run.active = null;
                run.reason = "Resource cleanup unconfirmed";
            } else {
                store.release(run.resource, run.id);
                clearResource(run);
                StepResult pending = run.pendingResult;
                run.pendingResult = null;
                if (pending != null) {
                    apply(run, pending);
                } else {
                    run.state = State.READY;
                    settleControl(run);
                }
            }
            store.saveReceipt(run.id, "release", assignment, signature);
            record(run, "resource_release", cleaned ? "confirmed" : "quarantined");
        });
    }

    // ----------------------------------------------------------- operator control

    public AutomationRun control(String id, Control requested) {
        if (requested == null) throw new IllegalArgumentException("Control required");
        return mutate(id, run -> {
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

    /** Replaces a run's data at a safe boundary, only if nobody changed the run since {@code expectedRevision}. */
    public AutomationRun updateData(String id, long expectedRevision, Map<String, Object> data) {
        if (data == null) throw new AutomationValidationException("INVALID_DATA", "Data container is required");
        try {
            if (mapper.writeValueAsBytes(data).length > MAX_DATA_BYTES)
                throw new AutomationValidationException("DATA_TOO_LARGE", "Run data exceeds 64 KiB");
        } catch (JsonProcessingException failure) {
            throw new AutomationValidationException("INVALID_DATA", "Data must be JSON serializable");
        }
        return mutate(id, run -> {
            if (run.revision != expectedRevision || run.active != null || run.resource != null
                    || !Set.of(State.PAUSED, State.WAITING, State.BLOCKED).contains(run.state))
                throw new IllegalStateException("Run data changed or execution is not at a safe boundary");
            run.data = mapper.convertValue(data, new TypeReference<>() {});
            record(run, "data_updated", Integer.toString(data.size()));
        });
    }

    public AutomationRun retryBlocked(String id, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Prerequisite repair evidence required");
        return mutate(id, run -> {
            if (run.state != State.BLOCKED || run.control != Control.RUN) throw new IllegalStateException("Only a blocked running request can be retried");
            run.reason = null;
            run.state = State.READY;
            record(run, "prerequisite_repaired", evidence);
        });
    }

    /** Records why a ready run is not being picked up, for operators. */
    public AutomationRun defer(String id, String reason) {
        return mutate(id, run -> { if (run.state == State.READY) run.reason = reason; });
    }

    // ------------------------------------------------------------ waits and time

    public AutomationRun event(String id, String eventId, String key) { return event(id, eventId, key, null); }

    /**
     * Delivers an event to a run. An event that arrives before the wait is kept and consumed when the wait starts;
     * one event satisfies one wait. Sending the same event again changes nothing.
     */
    public AutomationRun event(String id, String eventId, String key, String expiresAt) {
        requireMessage(eventId);
        if (key == null || key.isBlank()) throw new IllegalArgumentException("Event key required");
        Instant expiry = expiresAt == null ? null : Instant.parse(expiresAt);
        return mutate(id, run -> {
            var existing = store.event(run.id, eventId);
            if (existing.isPresent()) {
                Instant stored = existing.get().expiresAt() == null ? null : Instant.parse(existing.get().expiresAt());
                if (!Objects.equals(stored, expiry)) throw new IllegalStateException("Conflicting event expiry");
                if (!existing.get().key().equals(key)) throw new IllegalStateException("Conflicting wake event");
            } else {
                store.saveEvent(run.id, eventId, key, expiresAt);
            }
            if (!terminal(run)) wakeIfReady(run);
        });
    }

    public AutomationRun wake(String id) { return mutate(id, this::wakeIfReady); }

    public AutomationRun deadline(String id, String deadline) {
        if (deadline == null) throw new IllegalArgumentException("Deadline required");
        Instant.parse(deadline);
        return mutate(id, run -> {
            run.deadlineAt = deadline;
            record(run, "deadline", deadline);
        });
    }

    /** Moves a run whose owner stopped renewing its lease to reconciliation: the effect of its step is unknown. */
    public AutomationRun expire(String id) {
        return mutate(id, run -> {
            var owner = run.active != null ? run.active : run.resourceOwner;
            if (owner == null || Instant.parse(owner.expiresAt()).isAfter(now())) return;
            if (run.resource != null) store.quarantine(run.resource, run.id);
            run.state = State.RECONCILING;
            run.reason = "Assignment expired; effect unknown";
            run.active = null;
            record(run, "outcome_unknown", "lease_expired");
        });
    }

    // ------------------------------------------------------------------ recovery

    public AutomationRun confirmResourceCleanup(String id, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Cleanup evidence required");
        return mutate(id, run -> {
            if (run.state != State.RECONCILING || run.resource == null) throw new IllegalStateException("No quarantined resource");
            store.confirmCleanup(run.resource, run.id);
            clearResource(run);
            record(run, "cleanup_verified", evidence);
            // Confirming logout deliberately does not resolve business uncertainty.
        });
    }

    /**
     * An operator's decision about an uncertain effect. Confirmed: the verified result is applied as if the step had
     * reported it. Not confirmed: the step may run again.
     */
    public AutomationRun reconcile(String id, boolean effectConfirmed, StepResult verified, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Reconciliation evidence required");
        return mutate(id, run -> {
            if (run.state != State.RECONCILING) throw new IllegalStateException("Run is not reconciling");
            if (run.resource != null) throw new IllegalStateException("Resource quarantine must be resolved before business reconciliation");
            if (effectConfirmed) {
                var node = run.definition.nodes().get(run.node);
                if (verified == null || !verified.status().equals("completed") || !node.outcomes().containsKey(verified.code()))
                    throw new IllegalArgumentException("Verified declared business outcome required");
                if (!verified.output().keySet().containsAll(node.options().requiredOutput()))
                    throw new IllegalArgumentException("Verified output must satisfy the declared output contract");
                var settled = verified;
                // Keep the deliveries the uncertain step asked for when the operator confirms the same outcome.
                if (run.pendingResult != null && run.pendingResult.status().equals("completed")
                        && verified.code().equals(run.pendingResult.code()) && verified.intents().isEmpty())
                    settled = new StepResult(verified.status(), verified.code(), verified.output(), verified.eventKey(), verified.wakeAt(),
                            verified.effect(), verified.checkpoint(), run.pendingResult.intents());
                apply(run, settled);
            } else {
                run.state = State.READY;
                run.reason = null;
                settleControl(run);
            }
            record(run, "reconciled", evidence);
        });
    }

    // ---------------------------------------------------------------- deliveries

    /** Leases one pending delivery to a sender. */
    public AutomationRun claimDelivery(String id, String delivery, String owner, int seconds) {
        if (seconds < 1 || seconds > MAX_LEASE_SECONDS) throw new IllegalArgumentException("Invalid delivery lease");
        return mutate(id, run -> {
            int index = deliveryIndex(run, delivery);
            var d = run.deliveries.get(index);
            if (d.state().equals("DELIVERED") || d.state().equals("FAILED") || isFuture(d.leaseUntil()) || isFuture(d.retryAt()))
                throw new IllegalStateException("Delivery unavailable");
            run.deliveries.set(index, new Delivery(d.id(), d.destination(), d.payload(), "SENDING", d.attempts() + 1, null, owner,
                    now().plusSeconds(seconds).toString()));
        });
    }

    /** Records a delivery outcome. Failures retry a bounded number of times; success can wake a waiting step. */
    public AutomationRun settleDelivery(String id, String delivery, String owner, boolean success) {
        return mutate(id, run -> {
            int index = deliveryIndex(run, delivery);
            var d = run.deliveries.get(index);
            if (!owner.equals(d.owner()) || !d.state().equals("SENDING") || !isFuture(d.leaseUntil()))
                throw new IllegalStateException("Stale delivery owner");
            String state = success ? "DELIVERED" : d.attempts() >= DELIVERY_ATTEMPTS ? "FAILED" : "PENDING";
            run.deliveries.set(index, new Delivery(d.id(), d.destination(), d.payload(), state, d.attempts(),
                    success ? null : now().plusSeconds(DELIVERY_RETRY_SECONDS).toString(), null, null));
            if (success && store.event(run.id, "delivery:" + d.id()).isEmpty())
                store.saveEvent(run.id, "delivery:" + d.id(), "delivery:" + d.id(), null);
            wakeIfReady(run);
            record(run, "delivery", d.id() + ":" + (success ? "delivered" : "retry"));
        });
    }

    public AutomationRun retryDelivery(String id, String delivery, String evidence) {
        if (evidence == null || evidence.isBlank()) throw new IllegalArgumentException("Delivery recovery evidence required");
        return mutate(id, run -> {
            for (int i = 0; i < run.deliveries.size(); i++) {
                var d = run.deliveries.get(i);
                if (d.id().equals(delivery) && d.state().equals("FAILED")) {
                    run.deliveries.set(i, new Delivery(d.id(), d.destination(), d.payload(), "PENDING", 0, null, null, null));
                    record(run, "delivery_repaired", evidence);
                    return;
                }
            }
            throw new IllegalStateException("No failed delivery to repair");
        });
    }

    // ------------------------------------------------------------ state transitions

    /** Applies a step's result to the run: route to the next step, wait, retry, block or reconcile. */
    private void apply(AutomationRun run, StepResult result) {
        run.active = null;
        run.pendingResult = null;
        if (result.effect().equals("unknown") || result.status().equals("outcome_unknown")) {
            run.state = State.RECONCILING;
            run.reason = "OUTPUT_CONTRACT_INVALID".equals(result.code())
                    ? "Output contract invalid; external effect requires review" : "External effect unknown";
            return;
        }
        switch (result.status()) {
            case "completed" -> {
                String destination = run.definition.nodes().get(run.node).outcomes().get(result.code());
                if (destination == null) {
                    run.rejectedResult = result;
                    run.state = State.RECONCILING;
                    run.reason = "Undeclared outcome: " + result.code();
                    return;
                }
                record(run, "output", run.node + ":" + result.code());
                for (var intent : result.intents()) {
                    String deliveryId = run.operationKey + ":" + intent.key();
                    if (run.deliveries.stream().noneMatch(d -> d.id().equals(deliveryId)))
                        run.deliveries.add(new Delivery(deliveryId, intent.destination(), intent.payload(), "PENDING", 0, null, null, null));
                }
                run.outputs.put(run.node, result.output());
                run.node = destination;
                run.reason = null;
                run.state = run.definition.ends().contains(destination) ? State.COMPLETED : State.READY;
                if (run.state == State.READY) startVisit(run);
            }
            case "waiting" -> {
                run.waitKey = result.eventKey();
                run.wakeAt = result.wakeAt();
                run.state = State.WAITING;
                wakeIfReady(run);
            }
            case "failed" -> {
                run.reason = result.code();
                var options = run.definition.nodes().get(run.node).options();
                if (result.effect().equals("none") && result.code().equals("TRANSIENT") && run.visitRetries < options.retries()) {
                    run.visitRetries++;
                    run.retryAt = now().plusSeconds(options.retryDelaySeconds()).toString();
                    run.state = State.READY;
                } else {
                    run.state = result.effect().equals("confirmed") ? State.RECONCILING : State.BLOCKED;
                }
            }
            default -> throw new IllegalArgumentException("Unsupported result");
        }
        settleControl(run);
    }

    /** Makes a requested pause or stop effective, or restores the saved continuation on resume. */
    private void settleControl(AutomationRun run) {
        if (run.state == State.RECONCILING) return;
        if (run.control == Control.STOP) {
            run.state = State.STOPPED;
        } else if (run.control == Control.PAUSE && run.state != State.COMPLETED) {
            if (run.state != State.PAUSED) run.resumeState = run.state;
            run.state = State.PAUSED;
        } else if (run.state == State.PAUSED) {
            boolean blocked = run.resumeState == State.BLOCKED || run.resumeState == null && run.reason != null;
            run.state = blocked ? State.BLOCKED : run.waitKey != null || run.wakeAt != null ? State.WAITING : State.READY;
            run.resumeState = null;
        }
        if (run.control == Control.RUN && run.state == State.WAITING) wakeIfReady(run);
    }

    /** Ends a wait when its timer has passed or a matching event is available; a passed deadline blocks it. */
    private void wakeIfReady(AutomationRun run) {
        if (run.state != State.WAITING && run.state != State.PAUSED) return;
        if (run.deadlineAt != null && !Instant.parse(run.deadlineAt).isAfter(now())) {
            run.reason = "WAIT_DEADLINE_EXPIRED";
            run.waitKey = null;
            run.wakeAt = null;
            run.resumeState = State.BLOCKED;
            run.state = run.control == Control.PAUSE ? State.PAUSED : State.BLOCKED;
            return;
        }
        boolean ready = run.wakeAt != null && !Instant.parse(run.wakeAt).isAfter(now());
        if (!ready && run.waitKey != null) ready = store.consumeEvent(run.id, run.waitKey, now());
        if (ready) {
            run.waitKey = null;
            run.wakeAt = null;
            if (run.control == Control.RUN) run.state = State.READY;
        }
    }

    /** Whether the retained resource must be released before the run can continue with this result. */
    private boolean requiresRelease(AutomationRun run, StepResult result) {
        if (run.resource == null) return false;
        String destination = result.code() == null ? null : run.definition.nodes().get(run.node).outcomes().get(result.code());
        if (run.control != Control.RUN || !result.status().equals("completed") || destination == null || run.definition.ends().contains(destination))
            return true;
        var next = run.definition.nodes().get(destination);
        String provider = run.resourceProvider == null ? run.resource : run.resourceProvider;
        // Consecutive steps keep the session only when they use the same account through the same provider.
        return !run.resource.equals(ResourceKeys.resolve(next, run.input)) || !provider.equals(next.resource());
    }

    // ------------------------------------------------------------------- helpers

    private AutomationRun mutate(String id, java.util.function.Consumer<AutomationRun> change) {
        return store.mutate(TenantContext.requireTenantId(), id, run -> {
            boolean wasTerminal = terminal(run);
            change.accept(run);
            if (!wasTerminal && terminal(run) && run.parentRun != null) notifyParent(run);
        });
    }

    /**
     * Tells the parent, in the child's own transaction, that a child finished: event {@code child:<id>}, and
     * {@code children} once none of its children is still open. A parent step waits for either.
     */
    private void notifyParent(AutomationRun child) {
        String finished = "child:" + child.id;
        if (store.event(child.parentRun, finished).isEmpty()) store.saveEvent(child.parentRun, finished, finished, null);
        if (store.openChildren(child.tenant, child.parentRun, child.id) == 0 && store.event(child.parentRun, "children:" + child.id).isEmpty())
            store.saveEvent(child.parentRun, "children:" + child.id, "children", null);
    }

    /** True when the message was already accepted with the same content; refuses the same id with other content. */
    private boolean repeated(AutomationRun run, String kind, String message, String signature, String conflict) {
        var previous = store.receipt(run.id, kind, message);
        if (previous.isEmpty()) return false;
        if (!previous.get().equals(signature)) throw new IllegalStateException(conflict);
        return true;
    }

    /** Keeps a refused message from a former owner of this run as evidence for reconciliation. */
    private void keepLateEvidence(String id, String assignment, String worker, String incarnation, String message, String digest, StepResult result) {
        var run = get(id);
        boolean formerOwner = run.attempts.stream()
                .anyMatch(a -> a.id().equals(assignment) && a.worker().equals(worker) && a.incarnation().equals(incarnation));
        if (!formerOwner) return;
        mutate(id, state -> {
            int kept = store.lateCount(state.id);
            if (kept < LATE_EVIDENCE_LIMIT) store.saveLate(state.id, message, digest, kept < LATE_RESULT_LIMIT ? result : null);
        });
    }

    private void requireOwnership(AutomationRun run, String assignment, String worker, String incarnation) {
        var a = run.active;
        if (a == null || !a.id().equals(assignment) || !a.worker().equals(worker) || !a.incarnation().equals(incarnation)
                || !Instant.parse(a.expiresAt()).isAfter(now()))
            throw new IllegalStateException("Stale or foreign assignment");
    }

    private void startVisit(AutomationRun run) {
        run.visitId = newId();
        run.operationKey = run.id + ":" + run.visitId;
        run.visitRetries = 0;
        run.retryAt = null;
        run.checkpointSequence = 0;
        run.deadlineAt = null;
    }

    private static void clearResource(AutomationRun run) {
        run.resource = null;
        run.resourceOwner = null;
        run.resourceProvider = null;
    }

    private static int deliveryIndex(AutomationRun run, String delivery) {
        for (int i = 0; i < run.deliveries.size(); i++)
            if (run.deliveries.get(i).id().equals(delivery)) return i;
        throw new IllegalArgumentException("Delivery not found");
    }

    private void record(AutomationRun run, String type, String detail) {
        run.history.add(Map.of("type", type, "detail", detail, "at", now().toString(), "actor", TenantContext.requireCurrent().userId()));
    }

    private boolean isFuture(String instant) { return instant != null && Instant.parse(instant).isAfter(now()); }

    private Instant now() { return clock.instant(); }

    private static boolean terminal(AutomationRun run) {
        return run.state == State.COMPLETED || run.state == State.FAILED || run.state == State.STOPPED;
    }

    private static boolean invalidIdentity(String value) { return value == null || value.isBlank() || value.length() > 200; }

    private static void requireMessage(String value) {
        if (invalidIdentity(value)) throw new IllegalArgumentException("Invalid message identity");
    }

    private static String newId() { return UUID.randomUUID().toString(); }

    private String digest(Object object) {
        try {
            byte[] json = mapper.writeValueAsString(object).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (Exception failure) {
            throw new IllegalArgumentException("Invalid automation JSON", failure);
        }
    }

    /** SHA-256 of a jar, or of every class file under a classes directory in a stable order. */
    private static String artifactDigest(String location) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            var path = Path.of(URI.create(location));
            if (Files.isDirectory(path)) {
                try (var files = Files.walk(path)) {
                    for (var file : files.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
                        sha.update(path.relativize(file).toString().replace('\\', '/').getBytes(StandardCharsets.UTF_8));
                        sha.update(Files.readAllBytes(file));
                    }
                }
            } else {
                sha.update(Files.readAllBytes(path));
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot pin implementation artifact", failure);
        }
    }
}

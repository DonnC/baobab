package com.baobab.core.automation;

import com.baobab.core.exception.BaobabValidationException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.util.ClassUtils;

/** Executes one step per call, outside a DB transaction. Invoke from bounded app-owned execution capacity. */
public final class NativeAutomationExecutor {
    private final AutomationEngine engine;
    private final String incarnation = UUID.randomUUID().toString();
    private final Map<String, AutomationStep> handlers;
    private final Map<String, AutomationResourceProvider> providers;
    private final Map<String, Object> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> sessionProviders = new ConcurrentHashMap<>();
    private final Set<String> environment;
    /** Steps whose code changed while unfinished runs use them; those runs wait until they are settled. */
    private final Set<String> heldBack = new LinkedHashSet<>();
    private BiConsumer<AutomationStepContext,Exception> failureReporter=(context,failure)->{};
    public NativeAutomationExecutor onFailure(BiConsumer<AutomationStepContext,Exception> reporter) {
        this.failureReporter=Objects.requireNonNull(reporter); return this;
    }
    public NativeAutomationExecutor(AutomationEngine engine, List<AutomationStep> handlers, List<AutomationResourceProvider> providers) {
        this(engine, handlers, providers, Set.of());
    }
    public NativeAutomationExecutor(AutomationEngine engine, List<AutomationStep> handlers, List<AutomationResourceProvider> providers, Set<String> environment) {
        this.engine = engine;
        this.environment = Set.copyOf(environment);
        var usable = new LinkedHashMap<String, AutomationStep>();
        for (var handler : handlers) {
            try {
                engine.pinImplementation(handler.implementation(), ClassUtils.getUserClass(handler));
                usable.put(handler.implementation(), handler);
            } catch (IllegalStateException changedUnderRuns) {
                // Keep the server up so those runs can be stopped or reconciled; they wait instead of running new code.
                heldBack.add(handler.implementation());
                LoggerFactory.getLogger(NativeAutomationExecutor.class).error("Held back: {}", changedUnderRuns.getMessage());
            }
        }
        this.handlers = Collections.unmodifiableMap(usable);
        this.providers = providers.stream().collect(Collectors.toUnmodifiableMap(AutomationResourceProvider::key, Function.identity()));
        engine.requireRetainedNativeImplementations(handlers.stream().map(AutomationStep::implementation).collect(Collectors.toSet()));
    }
    /** Steps held back because their code changed under unfinished runs. */
    public Set<String> heldBack() { return Collections.unmodifiableSet(heldBack); }

    /** The step implementations this server runs itself. */
    public Set<String> implementations() { return handlers.keySet(); }
    public boolean canExecute(AutomationRun run) {
        if (run.resourceOwner != null && (!run.resourceOwner.worker().equals("native") || !run.resourceOwner.incarnation().equals(incarnation))) return false;
        if (run.state == AutomationRun.State.QUIESCING) return run.resource != null;
        var node = run.definition.nodes().get(run.node);
        return node != null && handlers.containsKey(node.implementation()) && environment.containsAll(node.options().requirements())
            && (node.resource() == null || providers.containsKey(node.resource()));
    }
    public AutomationRun execute(String runId) {
        AutomationRun before = engine.get(runId);
        if (before.state == AutomationRun.State.QUIESCING && before.resource != null)
            return releaseSession(before);
        if (before.state != AutomationRun.State.READY) throw new IllegalStateException("Run is not ready for native execution");
        String implementation = before.definition.nodes().get(before.node).implementation();
        AutomationStep handler = handlers.get(implementation);
        if (handler == null) throw new IllegalStateException("No native handler: " + implementation);
        String resource = before.definition.nodes().get(before.node).resource();
        if (resource != null && !providers.containsKey(resource)) throw new IllegalStateException("No resource provider: " + resource);
        var assignment = engine.claim(runId, "native", incarnation, implementation, 300, environment);
        StepResult result;
        var sequence = new AtomicLong();
        var context = new AutomationStepContext(before.input, before.checkpoint, before.outputs, assignment.operationKey(), null, () -> {
            var current = engine.get(runId);
            if (current.control != AutomationRun.Control.RUN || current.active == null || !current.active.id().equals(assignment.id()))
                throw new AutomationControlRequestedException(current.control.name());
            engine.heartbeat(runId, assignment.id(), "native", incarnation, 300);
        }, checkpoint -> engine.checkpoint(runId, assignment.id(), "native", incarnation, UUID.randomUUID().toString(), sequence.incrementAndGet(), checkpoint))
            .withData(before.data).withMetadata(metadata(before));
        try {
            Object session = null;
            if (resource != null) {
                session = sessions.get(runId);
                if (session == null) { session = providers.get(resource).acquire(context); sessions.put(runId, session); sessionProviders.put(runId,resource); }
                try { providers.get(resource).ensureValid(session); }
                catch (AutomationSessionExpiredException expired) {
                    providers.get(resource).release(session);
                    sessions.remove(runId);
                    session = providers.get(resource).acquire(context); sessions.put(runId, session);
                    providers.get(resource).ensureValid(session);
                }
            }
            result = handler.execute(context.withResource(session).withData(before.data));
        } catch (AutomationException failure) {
            result = failure.result();
            if (failure.effect()==AutomationException.Effect.UNKNOWN) report(context,failure);
        } catch (BaobabValidationException failure) {
            // Framework validation can be thrown after arbitrary app code: never infer no effect.
            result = StepResult.failed("FRAMEWORK_VALIDATION", "unknown");
            report(context,failure);
        } catch (Exception failure) {
            // Arbitrary handler code may have produced an external effect before throwing.
            result = StepResult.failed("HANDLER_EXCEPTION", "unknown");
            report(context,failure);
        }
        AutomationRun after = engine.result(runId, assignment.id(), "native", incarnation, UUID.randomUUID().toString(), result);
        if (after.state == AutomationRun.State.QUIESCING && resource != null) after = releaseSession(after);
        return after;
    }

    /** What a step may know about its run, including the document it works on when there is one. */
    static Map<String,Object> metadata(AutomationRun run) {
        var metadata = new LinkedHashMap<String,Object>(Map.of("runId", run.id, "tenant", run.tenant, "actor", run.actor));
        if (run.referenceType != null) { metadata.put("referenceType", run.referenceType); metadata.put("referenceId", run.referenceId); }
        if (run.parentRun != null) metadata.put("parentRun", run.parentRun);
        return metadata;
    }

    private void report(AutomationStepContext context, Exception failure) {
        try { failureReporter.accept(context,failure); }
        catch (RuntimeException unavailable) {
            LoggerFactory.getLogger(getClass()).warn("Automation failure logging unavailable; run reconciliation remains authoritative",unavailable);
        }
    }

    private AutomationRun releaseSession(AutomationRun run) {
        var owner = run.resourceOwner;
        if (owner == null || !owner.worker().equals("native") || !owner.incarnation().equals(incarnation))
            throw new IllegalStateException("Session belongs to another native executor");
        boolean cleaned = false;
        try {
            Object session = sessions.remove(run.id);
            String provider=sessionProviders.remove(run.id);
            if (session != null) { providers.get(provider==null?run.resource:provider).release(session); cleaned = true; }
        } catch (Exception failure) { /* Engine quarantines uncertain cleanup. */ }
        return engine.release(run.id, owner.id(), "native", incarnation, cleaned);
    }
}

package com.baobab.core.hooks;

import com.baobab.core.exception.BaobabHookInvocationException;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.module.AppsTurnedOff;
import com.baobab.core.utils.BaobabConstants;
import java.time.Duration;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Central runtime registry for document lifecycle hooks.
 */
@Slf4j
public class HookManager {

    private final Map<String, List<HookRegistration>> handlers = new ConcurrentHashMap<>();
    private final Map<HookEvent, List<HookRegistration>> systemHandlers = new ConcurrentHashMap<>();
    private final AsyncHookDispatcher asyncDispatcher;
    private final BaobabMetrics metrics;
    private final AtomicLong registrationSequence = new AtomicLong();

    public HookManager() {
        this(null, null);
    }

    public HookManager(AsyncHookDispatcher asyncDispatcher) {
        this(asyncDispatcher, null);
    }

    public HookManager(AsyncHookDispatcher asyncDispatcher, BaobabMetrics metrics) {
        this.asyncDispatcher = asyncDispatcher;
        this.metrics = metrics;
    }

    public void register(String documentType, HookEvent event, DocumentHook handler) {
        register(documentType, event, 100, handler);
    }

    public void register(String documentType, HookEvent event, int order, DocumentHook handler) {
        register(
                documentType,
                event,
                HookSource.ANNOTATED,
                HookExecutionMode.SYNC,
                order,
                handler,
                documentType + "." + event.name());
    }

    public void registerAsync(String documentType, HookEvent event, DocumentHook handler) {
        registerAsync(documentType, event, 100, handler);
    }

    public void registerAsync(String documentType, HookEvent event, int order, DocumentHook handler) {
        registerAsync(documentType, event, order, handler, documentType + "." + event.name());
    }

    /**
     * An async hook with its own key, such as {@code com.acme.Hooks#afterSave}: a hook that waits as a background job is
     * found again by it, so two hooks on one type and event never stand in for each other.
     */
    public void registerAsync(String documentType, HookEvent event, int order, DocumentHook handler, String key) {
        register(documentType, event, HookSource.ANNOTATED, HookExecutionMode.ASYNC, order, handler, key);
    }

    /** A hook with its own key, shown in logs and metrics. */
    public void register(String documentType, HookEvent event, int order, DocumentHook handler, String key) {
        register(documentType, event, HookSource.ANNOTATED, HookExecutionMode.SYNC, order, handler, key);
    }

    public void register(String documentType, HookEvent event, Consumer<Object> handler) {
        register(documentType, event, (document, context) -> handler.accept(document));
    }

    public void registerSystemHook(HookEvent event, DocumentHook handler) {
        registerSystemHook(event, HookExecutionMode.SYNC, 0, handler, "system." + event.name());
    }

    public void registerSystemAsyncHook(HookEvent event, DocumentHook handler) {
        registerSystemHook(event, HookExecutionMode.ASYNC, 0, handler, "system." + event.name());
    }

    /** Set while an app's hook on every document type runs, so what it saves does not call it again. */
    private static final ThreadLocal<Boolean> IN_EVERY_DOCUMENT = new ThreadLocal<>();
    private final Set<String> everyDocumentKeys = ConcurrentHashMap.newKeySet();

    /**
     * An app's hook on every document type, from {@code @BaobabHook(resource = "*", mode = ASYNC)}: after save or after
     * delete only, always after commit on the bounded hook queue, so it never adds time to a save. Records it saves
     * do not call it again.
     */
    public void registerEveryDocument(HookEvent event, int order, DocumentHook handler, String key) {
        if (event != HookEvent.AFTER_SAVE && event != HookEvent.AFTER_DELETE) {
            throw new IllegalStateException("A hook on every document type (" + key + ") can only be AFTER_SAVE or AFTER_DELETE.");
        }
        everyDocumentKeys.add(key);
        DocumentHook guarded = (document, context) -> {
            IN_EVERY_DOCUMENT.set(Boolean.TRUE);
            try {
                handler.run(document, context);
            } finally {
                IN_EVERY_DOCUMENT.remove();
            }
        };
        registerSystemHook(event, HookExecutionMode.ASYNC, order, guarded, key);
    }

    private boolean selfCaused(HookRegistration registration) {
        return Boolean.TRUE.equals(IN_EVERY_DOCUMENT.get()) && everyDocumentKeys.contains(registration.description());
    }

    public void registerDocumentListener(String documentType, HookEvent event, int order, DocumentHook handler,
            String description) {
        register(documentType, event, HookSource.DOCUMENT_LISTENER, HookExecutionMode.SYNC, order, handler,
                description);
    }

    public void execute(String documentType, HookEvent event, BaobabDocument document, HookContext context) {
        HookContext resolvedContext = ensureContext(documentType, event, document, context);
        List<HookRegistration> registrations = registrationsFor(documentType, event);
        List<HookRegistration> asyncRegistrations = new ArrayList<>();

        for (HookRegistration registration : registrations) {
            if (turnedOff(registration) || selfCaused(registration)) continue;
            if (registration.executionMode() == HookExecutionMode.ASYNC) {
                asyncRegistrations.add(registration);
                continue;
            }
            invokeSyncRegistration(registration, document, resolvedContext);
        }

        if (asyncDispatcher != null) {
            asyncDispatcher.dispatch(asyncRegistrations, document, resolvedContext);
            return;
        }

        for (HookRegistration registration : asyncRegistrations) {
            try {
                registration.handler().run(document, resolvedContext);
            } catch (Exception exception) {
                log.warn(
                        "Async hook [{}] failed for {}/{} without dispatcher: {}",
                        registration.description(),
                        documentType,
                        event,
                        exception.getMessage(),
                        exception);
            }
        }
    }

    /** A hook of an app that is turned off does not run; its description starts with its class name. */
    private static boolean turnedOff(HookRegistration registration) {
        return AppsTurnedOff.any() && registration.description() != null
                && AppsTurnedOff.appOfCode(registration.description()).isPresent();
    }

    public void fire(String documentType, HookEvent event, BaobabDocument document, HookContext context) {
        execute(documentType, event, document, context);
    }

    public boolean hasSyncHooks(String documentType, HookEvent... events) {
        for (HookEvent event : events) {
            if (systemHandlers.getOrDefault(event, List.of()).stream().anyMatch(this::isSync)) {
                return true;
            }
            if (handlers.getOrDefault(key(documentType, event), List.of()).stream().anyMatch(this::isSync)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasHooks(String documentType, HookEvent... events) {
        for (HookEvent event : events) {
            if (!systemHandlers.getOrDefault(event, List.of()).isEmpty()) {
                return true;
            }
            if (!handlers.getOrDefault(key(documentType, event), List.of()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void register(
            String documentType,
            HookEvent event,
            HookSource source,
            HookExecutionMode executionMode,
            int order,
            DocumentHook handler,
            String description) {
        validateExecutionMode(event, executionMode);
        handlers.computeIfAbsent(key(documentType, event), ignored -> new CopyOnWriteArrayList<>())
                .add(new HookRegistration(
                        documentType,
                        event,
                        source,
                        executionMode,
                        handler,
                        description,
                        order,
                        registrationSequence.incrementAndGet()));
    }

    private void registerSystemHook(
            HookEvent event,
            HookExecutionMode executionMode,
            int order,
            DocumentHook handler,
            String description) {
        validateExecutionMode(event, executionMode);
        systemHandlers.computeIfAbsent(event, ignored -> new CopyOnWriteArrayList<>())
                .add(new HookRegistration(
                        "*",
                        event,
                        HookSource.SYSTEM,
                        executionMode,
                        handler,
                        description,
                        order,
                        registrationSequence.incrementAndGet()));
    }

    private HookContext ensureContext(
            String documentType,
            HookEvent event,
            BaobabDocument document,
            HookContext context) {
        if (context != null) {
            return context.event() == event ? context : context.forEvent(event);
        }
        return HookContext.fromTenantContext(
                document,
                null,
                event,
                Map.of(
                        BaobabConstants.Metadata.DOCUMENT_TYPE, documentType,
                        BaobabConstants.Metadata.EVENT, event.name()));
    }

    /** The async hook of this description on this type and event, for running a hook that waited as a job. */
    /** The one async hook with this key; empty when none, or when several share it and the right one can't be told. */
    Optional<HookRegistration> asyncRegistration(String documentType, HookEvent event, String description) {
        List<HookRegistration> found = registrationsFor(documentType, event).stream()
                .filter(registration -> registration.executionMode() == HookExecutionMode.ASYNC && Objects.equals(description, registration.description()))
                .limit(2).toList();
        return found.size() == 1 ? Optional.of(found.get(0)) : Optional.empty();
    }

    private List<HookRegistration> registrationsFor(String documentType, HookEvent event) {
        List<HookRegistration> registrations = new ArrayList<>();
        List<HookRegistration> system = systemHandlers.get(event);
        if (system != null) {
            registrations.addAll(system);
        }
        List<HookRegistration> specific = handlers.get(key(documentType, event));
        if (specific != null) {
            registrations.addAll(specific);
        }
        registrations.sort(Comparator
                .comparingInt((HookRegistration registration) -> registration.source().precedence())
                .thenComparingInt(HookRegistration::order)
                .thenComparingLong(HookRegistration::registrationSequence));
        return registrations;
    }

    private void invokeSyncRegistration(HookRegistration registration, BaobabDocument document, HookContext context) {
        long startedAt = System.nanoTime();
        try {
            registration.handler().run(document, context);
            recordHookMetric(registration, startedAt);
        } catch (Exception exception) {
            recordHookFailure(registration);
            BaobabHookInvocationException.refusal(exception).ifPresent(refusal -> {
                throw refusal;
            });
            throw new HookExecutionException(
                    "Failed to execute hook [" + registration.description() + "] for "
                            + registration.resource() + "/" + registration.event(),
                    exception);
        }
    }

    private String key(String documentType, HookEvent event) {
        return documentType + ":" + event.name();
    }

    private void validateExecutionMode(HookEvent event, HookExecutionMode executionMode) {
        if (executionMode == HookExecutionMode.ASYNC && switch (event) {
            case BEFORE_VALIDATE, BEFORE_SAVE, BEFORE_DELETE, WORKFLOW_TRANSITION, BEFORE_SUBMIT, BEFORE_CANCEL -> true;
            case AFTER_SAVE, AFTER_DELETE, WORKFLOW_TRANSITIONED, ON_SUBMIT, ON_CANCEL, ON_AMEND -> false;
        }) {
            throw new BaobabValidationException("Async hooks are only supported for AFTER_*, ON_* and WORKFLOW_TRANSITIONED events");
        }
    }

    private boolean isSync(HookRegistration registration) {
        return registration.executionMode() == HookExecutionMode.SYNC;
    }

    private void recordHookMetric(HookRegistration registration, long startedAt) {
        if (metrics == null) {
            return;
        }
        metrics.recordTimer(
                BaobabConstants.Metrics.HOOK_EXECUTION,
                Duration.ofNanos(System.nanoTime() - startedAt).toMillis(),
                registration.metricTags());
    }

    private void recordHookFailure(HookRegistration registration) {
        if (metrics == null) {
            return;
        }
        metrics.incrementCounter(
                BaobabConstants.Metrics.HOOK_FAILURE,
                registration.metricTags());
    }
}

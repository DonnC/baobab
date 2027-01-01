package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobQueues;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import java.time.temporal.TemporalAccessor;
import java.util.Collection;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Async hooks that found the server full become background jobs here, so none is lost: the job runs the hook later,
 * as the person who saved, with the same event: the record as it was saved and its previous version, so
 * {@code hasChanged} and old values mean what they meant. When those copies are too large for a job (over 48 KiB
 * together), the hook gets the record as it is when the job runs, with no previous version, and
 * {@code context.metadata().get("replayed")} is {@code "current"} instead of {@code "event"}. Shared lifecycle state
 * that only lived in memory is not kept. Only hooks after a save, a workflow move, a submit, cancel or amend, on a record that stays; the
 * others run on the saving request's thread instead.
 */
@Component(AsyncHookReplay.BEAN)
@Slf4j
public class AsyncHookReplay {
    static final String BEAN = "baobabAsyncHookReplay";
    private static final Set<HookEvent> MOVABLE = Set.of(HookEvent.AFTER_SAVE, HookEvent.WORKFLOW_TRANSITIONED,
            HookEvent.ON_SUBMIT, HookEvent.ON_CANCEL, HookEvent.ON_AMEND);

    private final ObjectProvider<HookManager> hooks;
    private final ObjectProvider<AsyncHookDispatcher> dispatcher;
    private final ObjectProvider<DocumentServiceRegistry> documents;
    private final ObjectProvider<JobManager> jobs;

    public AsyncHookReplay(ObjectProvider<HookManager> hooks, ObjectProvider<AsyncHookDispatcher> dispatcher,
                           ObjectProvider<DocumentServiceRegistry> documents, ObjectProvider<JobManager> jobs) {
        this.hooks = hooks;
        this.dispatcher = dispatcher;
        this.documents = documents;
        this.jobs = jobs;
    }

    /** Whether this hook can wait as a job: after a save or a workflow move, on a record with a name, with jobs set up. */
    boolean canMove(HookRegistration registration, BaobabDocument document) {
        return MOVABLE.contains(registration.event()) && document != null && document.getName() != null
                && jobs.getIfAvailable() != null && documents.getIfAvailable() != null
                // The job finds the hook again by its key: a key two hooks share can't be moved.
                && hooks.getObject().asyncRegistration(registration.resource(), registration.event(), registration.description())
                        .filter(found -> found == registration).isPresent();
    }

    /** Copies of the event's records a job keeps, at most this many characters together; past it, the record is read again. */
    static final int MOST_SNAPSHOT_CHARS = 48 * 1024;

    /** Queues the hook as a background job, with who saved, which record, and the event's copies when they fit. */
    void move(HookRegistration registration, BaobabDocument document, HookContext context) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("resource", registration.resource());
        args.put("event", registration.event().name());
        args.put("hook", registration.description());
        args.put("record", document.getName());
        args.put("tenant", context.tenantId());
        args.put("user", context.userId());
        args.put("roles", new ArrayList<>(context.roles()));
        args.put("system", context.systemMode());
        args.put("metadata", plain(context.metadata()));
        keepEvent(args, registration.resource(), document, context.oldDocument());
        jobs.getObject().enqueue(BEAN, "replay", args, JobOptions.builder()
                .queue(JobQueues.SHORT).label(label(registration.description()))
                .referenceType(registration.resource()).referenceName(document.getName()).build());
    }

    private void keepEvent(Map<String, Object> args, String resource, BaobabDocument saved, BaobabDocument previous) {
        try {
            var service = documents.getObject().getServiceByName(resource).orElse(null);
            if (service == null) return;
            String savedCopy = service.storedSnapshot(resource, saved);
            String previousCopy = previous == null ? null : service.storedSnapshot(resource, previous);
            if (savedCopy.length() + (previousCopy == null ? 0 : previousCopy.length()) > MOST_SNAPSHOT_CHARS) return;
            args.put("saved", savedCopy);
            if (previousCopy != null) args.put("previous", previousCopy);
        } catch (RuntimeException notKept) {
            log.debug("The event's copies of {} {} are not kept: {}", resource, saved.getName(), notKept.getMessage());
        }
    }

    /** The event's details a job can keep: text, numbers, flags, and lists and maps of them (a workflow's from, to, action). */
    @SuppressWarnings("unchecked")
    static Map<String, Object> plain(Map<String, Object> metadata) {
        Map<String, Object> kept = new LinkedHashMap<>();
        if (metadata == null) return kept;
        metadata.forEach((key, value) -> {
            Object simple = simple(value, 0);
            if (simple != null || value == null) kept.put(key, simple);
        });
        return kept;
    }

    private static Object simple(Object value, int depth) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof Enum<?> constant) return constant.name();
        if (value instanceof TemporalAccessor || value instanceof UUID) return value.toString();
        if (depth > 3) return null;
        if (value instanceof Collection<?> items) {
            List<Object> list = new ArrayList<>();
            for (Object item : items) list.add(simple(item, depth + 1));
            return list;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(String.valueOf(key), simple(item, depth + 1)));
            return copy;
        }
        return null;
    }

    private static String label(String hook) {
        String label = "Hook that waited: " + hook;
        return label.length() <= 140 ? label : label.substring(0, 139) + "…";
    }

    /** Runs a hook that waited, as the person who saved, with the event's copies when kept; skipped when the record is gone. */
    @BaobabJob(label = "Run a hook that waited", queue = JobQueues.SHORT)
    @SuppressWarnings("unchecked")
    public void replay(Map<String, Object> args) {
        String resource = (String) args.get("resource");
        HookEvent event = HookEvent.valueOf((String) args.get("event"));
        String description = (String) args.get("hook");
        String record = (String) args.get("record");
        String tenant = (String) args.get("tenant");
        HookRegistration registration = hooks.getObject().asyncRegistration(resource, event, description).orElse(null);
        if (registration == null) {
            log.warn("Hook {} on {} {} is no longer installed, or its key is shared by another hook; nothing to run.", description, resource, record);
            return;
        }
        BaobabDocument current = TenantContext.callAs(TenantContext.system(tenant), () -> documents.getObject()
                .getServiceByName(resource).flatMap(service -> service.getDocument(resource, record)).map(BaobabDocument.class::cast).orElse(null));
        if (current == null) {
            log.info("Hook {} skipped: {} {} was deleted while the hook waited.", description, resource, record);
            return;
        }
        List<String> roles = args.get("roles") instanceof List<?> list ? (List<String>) list : List.of();
        TenantExecution saver = new TenantExecution(tenant, (String) args.get("user"), Set.copyOf(roles), Boolean.TRUE.equals(args.get("system")));
        Map<String, Object> metadata = new LinkedHashMap<>(args.get("metadata") instanceof Map<?, ?> kept ? (Map<String, Object>) kept : Map.of());
        metadata.put("delayed", true);
        BaobabDocument document = current;
        BaobabDocument previous = null;
        if (args.get("saved") instanceof String savedCopy) {
            var service = documents.getObject().getServiceByName(resource).orElseThrow();
            document = service.fromStoredSnapshot(resource, savedCopy);
            if (args.get("previous") instanceof String previousCopy) previous = service.fromStoredSnapshot(resource, previousCopy);
            metadata.put("replayed", "event");
        } else {
            metadata.put("replayed", "current");
        }
        BaobabDocument asSaved = document;
        BaobabDocument before = previous;
        HookContext context = TenantContext.callAs(saver, () -> HookContext.fromTenantContext(asSaved, before, event, metadata));
        // A failure is logged as for any async hook, and fails this job so Background Jobs shows it.
        Exception failed = dispatcher.getObject().runNow(registration, document, context);
        if (failed != null) throw new IllegalStateException("Hook " + description + " failed: " + failed.getMessage(), failed);
    }
}

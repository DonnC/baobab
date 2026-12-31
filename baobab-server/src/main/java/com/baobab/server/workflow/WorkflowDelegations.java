package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.document.WorkflowDelegation;
import com.baobab.core.document.WorkflowStepPool;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordSharing;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.service.WorkflowDelegationService;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Workflow Delegations: while one is active, its delegate may decide the delegator's approvals. The delegate counts as
 * the delegator and is recorded as acting for them. Active delegations are read once a minute per workspace, all of them,
 * a page at a time; anyone may delegate their own approvals, people who manage workflows anyone's.
 */
@Component
@Slf4j
class WorkflowDelegations {
    private static final int MAX_PER_DELEGATE = 20;
    private static final int MAX_SHARED = 500;
    private static final long CACHE_MILLIS = 60_000;

    /** One active delegation, with both people by email. */
    record Active(String delegator, String delegate, String documentType, LocalDate ends, String reason) {
        boolean covers(String type) {
            return documentType == null || documentType.isBlank() || documentType.equals(type);
        }

        /** When access given for it ends: the start of the day after {@code ends}. */
        Instant until() {
            return ends.plusDays(1).atStartOfDay(com.baobab.core.Baobab.settings().regional().timeZone()).toInstant();
        }
    }

    private record Cached(long at, long generation, long shared, List<Active> active) {}

    private final WorkflowDelegationService delegations;
    private final GenericDocumentService documents;
    private final WorkflowStore store;
    private final WorkflowPeople people;
    private final BaobabRecordSharing sharing;
    private final BaobabSecurityService security;
    private final Map<String, Cached> byTenant = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();
    private WorkflowChanges changes;

    /** Shares each delegation change with the other servers, so their copies are dropped at once too. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void changes(WorkflowChanges changes) {
        this.changes = changes;
    }

    private void changed() {
        generation.incrementAndGet();
        if (changes != null) changes.touched(WorkflowChanges.DELEGATIONS);
    }

    private long shared() {
        return changes == null ? 0 : changes.generation(WorkflowChanges.DELEGATIONS);
    }

    WorkflowDelegations(WorkflowDelegationService delegations, GenericDocumentService documents, WorkflowStore store, WorkflowPeople people,
            BaobabRecordSharing sharing, BaobabSecurityService security, HookManager hooks) {
        this.delegations = delegations;
        this.documents = documents;
        this.store = store;
        this.people = people;
        this.sharing = sharing;
        this.security = security;
        hooks.registerSystemHook(HookEvent.BEFORE_SAVE, this::beforeSave);
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, this::afterSave);
        hooks.registerSystemHook(HookEvent.AFTER_DELETE, (document, context) -> {
            if (BaobabConstants.Resources.WORKFLOW_DELEGATION.equals(context.documentType())) changed();
        });
    }

    /** Delegations in force today in the current workspace. */
    List<Active> active() {
        String tenant = TenantContext.requireTenantId();
        Cached cached = byTenant.get(tenant);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at() < CACHE_MILLIS && cached.generation() == generation.get()
                && cached.shared() == shared()) return cached.active();
        LocalDate today = com.baobab.core.Baobab.settings().today();
        // Every active delegation, a page at a time: one left out would quietly stop a delegate deciding.
        List<WorkflowDelegation> rows = com.baobab.core.persistence.BaobabPages.all((filters, order, size) ->
                delegations.getList(BaobabConstants.Resources.WORKFLOW_DELEGATION, filters, order, size, 0), List.of(
                new FilterCriterion(WorkflowDelegation.ENABLED, SqlFilterOperator.EQ, true),
                new FilterCriterion(WorkflowDelegation.ENDS_ON, SqlFilterOperator.GTE, today),
                new FilterCriterion(WorkflowDelegation.STARTS_ON, SqlFilterOperator.LTE, today)));
        Map<String, String> emails = emails(rows.stream().flatMap(row -> java.util.stream.Stream.of(row.getDelegator(), row.getDelegate())).toList());
        List<Active> active = new ArrayList<>();
        for (WorkflowDelegation row : rows) {
            String from = emails.get(row.getDelegator());
            String to = emails.get(row.getDelegate());
            if (from != null && to != null && !from.equals(to))
                active.add(new Active(from, to, row.getDocumentType(), row.getEndsOn(), row.getReason() == null ? "" : row.getReason()));
        }
        List<Active> result = List.copyOf(active);
        byTenant.put(tenant, new Cached(now, generation.get(), shared(), result));
        return result;
    }

    /** The delegations a person may act through now, for one document type, at most {@link #MAX_PER_DELEGATE}. */
    List<Active> forDelegate(String email, String documentType) {
        return active().stream().filter(a -> a.delegate().equals(email) && (documentType == null || a.covers(documentType)))
                .limit(MAX_PER_DELEGATE).toList();
    }

    /** Pool keys a delegator's steps are filed under: them, and each role they hold. */
    List<String> delegatorKeys(Active delegation, Map<String, Set<String>> rolesCache) {
        return people.poolKeys(delegation.delegator(), people.rolesOf(delegation.delegator(), rolesCache));
    }

    /** Active delegations for a document type whose delegator is in one of a step's pools. */
    List<Active> matching(Collection<String> stepKeys, String documentType) {
        Set<String> keys = Set.copyOf(stepKeys);
        Map<String, Set<String>> roles = new HashMap<>();
        return active().stream().filter(a -> a.covers(documentType))
                .filter(a -> delegatorKeys(a, roles).stream().anyMatch(keys::contains)).toList();
    }

    /** Lets the delegate open a record until the delegation ends. A share that cannot be made is logged and skipped. */
    void share(Active delegation, BaobabDocument record) {
        try {
            TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()), () -> sharing.share(record,
                    RecordGrant.user(delegation.delegate()).until(delegation.until()).because("Deciding for " + delegation.delegator())));
        } catch (BaobabException skipped) {
            log.warn("Delegate share of {} with {} skipped: {}", record.getName(), delegation.delegate(), skipped.getMessage());
        }
    }

    private void beforeSave(Document document, HookContext context) {
        if (!(document instanceof WorkflowDelegation row) || !BaobabConstants.Resources.WORKFLOW_DELEGATION.equals(context.documentType())) return;
        if (row.getDelegator() == null || row.getDelegate() == null) throw new BaobabValidationException("Choose whose approvals and who handles them.");
        if (row.getDelegator().equals(row.getDelegate())) throw new BaobabValidationException("A person cannot delegate to themselves.");
        if (row.getStartsOn() == null || row.getEndsOn() == null) throw new BaobabValidationException("Give the first and last day.");
        if (row.getEndsOn().isBefore(row.getStartsOn())) throw new BaobabValidationException("The last day comes before the first.");
        if (row.getEnabled() == null) row.setEnabled(true);
        // What lists and My approvals call it: who decides for whom.
        row.setTitle(displayName(row.getDelegate()) + " for " + displayName(row.getDelegator()));
        if (TenantContext.current().map(execution -> execution.systemMode()).orElse(true)) return;
        String mine = security.currentSnapshot() == null || security.currentSnapshot().currentUser() == null ? null
                : WorkflowPeople.normal(security.currentSnapshot().currentUser().email());
        String delegator = emails(List.of(row.getDelegator())).get(row.getDelegator());
        boolean own = mine != null && mine.equals(delegator);
        BaobabDocument old = context.oldDocument() instanceof BaobabDocument previous ? previous : null;
        if (old != null && !own) {
            Object before = old.fieldValue(WorkflowDelegation.DELEGATOR);
            own = mine != null && before != null && mine.equals(emails(List.of(before.toString())).get(before.toString())) && row.getDelegator().equals(before.toString());
        }
        if (!own && !manages())
            throw new BaobabPermissionDeniedException("You may delegate only your own approvals.");
    }

    private void afterSave(Document document, HookContext context) {
        if (!(document instanceof WorkflowDelegation row) || !BaobabConstants.Resources.WORKFLOW_DELEGATION.equals(context.documentType())) return;
        changed();
        LocalDate today = com.baobab.core.Baobab.settings().today();
        if (!Boolean.TRUE.equals(row.getEnabled()) || row.getStartsOn() == null || row.getStartsOn().isAfter(today) || row.getEndsOn().isBefore(today)) return;
        active().stream().filter(a -> a.ends().equals(row.getEndsOn()) && emails(List.of(row.getDelegate())).containsValue(a.delegate()))
                .filter(a -> emails(List.of(row.getDelegator())).containsValue(a.delegator()))
                .findFirst().ifPresent(this::shareOpenSteps);
    }

    /** Shares the delegator's open steps with the delegate, at most {@link #MAX_SHARED}. */
    private void shareOpenSteps(Active delegation) {
        Set<String> done = new LinkedHashSet<>();
        for (WorkflowStepPool pool : store.openPools(delegatorKeys(delegation, new HashMap<>()), null, false, MAX_SHARED, 0)) {
            if (!delegation.covers(pool.getReferenceType()) || !done.add(pool.getReferenceType() + "\u0000" + pool.getReferenceName())) continue;
            documents.getDocument(pool.getReferenceType(), pool.getReferenceName()).ifPresent(record -> share(delegation, record));
        }
    }

    private boolean manages() {
        return security.hasDocumentPermission(BaobabConstants.Resources.WORKFLOW, "write");
    }

    /** User ids (or emails) to normalised emails, in one query. */
    /** A person's display name, else their email, for a User link value (an id or an email). */
    private String displayName(String id) {
        // Read as the workspace: the title names people the delegator chose, whatever the delegator may read of users.
        return com.baobab.core.Baobab.asSystem(() -> lookUpName(id));
    }

    private String lookUpName(String id) {
        return documents.getDocument(BaobabConstants.Resources.USER, id)
                .or(() -> documents.getList(BaobabConstants.Resources.USER, List.of(new com.baobab.core.persistence.FilterCriterion("email",
                        com.baobab.core.persistence.SqlFilterOperator.EQ, id)), 1, 0).stream().findFirst())
                .map(user -> {
                    Object name = user.fieldValue("display_name");
                    Object email = user.fieldValue("email");
                    return name != null && !name.toString().isBlank() ? name.toString() : email == null ? id : email.toString();
                }).orElse(id);
    }

    private Map<String, String> emails(Collection<String> ids) {
        Map<String, String> result = new HashMap<>();
        List<String> lookup = new ArrayList<>();
        for (String id : new LinkedHashSet<>(ids)) {
            if (id == null) continue;
            if (id.contains("@")) result.put(id, WorkflowPeople.normal(id));
            else lookup.add(id);
        }
        // Links hold the user's id; each lookup is one indexed read, and the active list is read once a minute.
        for (String id : lookup)
            documents.getDocument(BaobabConstants.Resources.USER, id).map(user -> user.fieldValue("email"))
                    .ifPresent(email -> result.put(id, WorkflowPeople.normal(email.toString())));
        return result;
    }
}

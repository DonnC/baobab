package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.document.WorkflowAction;
import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.document.WorkflowStep;
import com.baobab.core.document.WorkflowStepPool;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConditions;
import com.baobab.core.workflow.BaobabWorkflows;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.WorkflowDefinition;
import com.baobab.server.api.RecordTitle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The workflow reads: a record's journey, My approvals and route previews. My approvals reads candidate steps from the
 * pool index by the person's keys (their email and roles), then the steps, instances, decisions and records of a whole
 * page in a few batched queries, and keeps those the person may act on now.
 */
@Component
class WorkflowQueries {
    /** Most candidate rows My approvals looks at for one page or count. */
    /** Open-step rows read per round when looking for someone's work. */
    static final int CHUNK = 200;
    /** Most open-step rows one request reads; past it, the answer says there may be more. */
    static final int SCAN = 5000;
    /** The badge counts up to this many, then shows that there are more. */
    static final int COUNT = 500;
    private static final int JOURNEY_PAGE = 50;

    private final WorkflowStore store;
    private final WorkflowSteps steps;
    private final WorkflowPeople people;
    private final WorkflowCatalog catalog;
    private final WorkflowNames names;
    private final com.baobab.core.security.BaobabReadableRecords readable;
    private final GenericDocumentService documents;
    private final BResourceRegistry registry;
    private final BaobabRecordAccess access;

    private final WorkflowDelegations delegations;
    private final com.baobab.core.security.BaobabFieldPolicies policies;
    private final com.baobab.core.security.BaobabSecurityService security;

    WorkflowQueries(WorkflowStore store, WorkflowSteps steps, WorkflowPeople people, WorkflowCatalog catalog, GenericDocumentService documents,
            BResourceRegistry registry, BaobabRecordAccess access, WorkflowDelegations delegations,
            com.baobab.core.security.BaobabFieldPolicies policies, com.baobab.core.security.BaobabSecurityService security,
            WorkflowNames names, com.baobab.core.security.BaobabReadableRecords readable) {
        this.names = names;
        this.readable = readable;
        this.policies = policies;
        this.security = security;
        this.delegations = delegations;
        this.store = store;
        this.steps = steps;
        this.people = people;
        this.catalog = catalog;
        this.documents = documents;
        this.registry = registry;
        this.access = access;
    }

    BaobabWorkflows.Journey journey(String documentType, String name, int page) {
        BaobabDocument record = steps.readable(documentType, name);
        Optional<WorkflowInstance> instance = store.instance(documentType, record.getId().toString());
        if (instance.isEmpty()) return new BaobabWorkflows.Journey(List.of(), false);
        List<WorkflowStep> rows = store.steps(instance.get().getName(), JOURNEY_PAGE + 1, Math.max(0, page) * JOURNEY_PAGE);
        boolean more = rows.size() > JOURNEY_PAGE;
        if (more) rows = rows.subList(0, JOURNEY_PAGE);
        Map<String, List<WorkflowAction>> byStep = store.decisions(rows.stream().map(WorkflowStep::getName).toList()).stream()
                .collect(Collectors.groupingBy(WorkflowAction::getStep, LinkedHashMap::new, Collectors.toList()));
        Map<String, String> names = displayNames(byStep.values().stream().flatMap(List::stream)
                .flatMap(d -> java.util.stream.Stream.of(d.getCompletedBy(), d.getActedBy())).filter(java.util.Objects::nonNull).collect(Collectors.toSet()));
        List<BaobabWorkflows.Step> result = new ArrayList<>();
        for (WorkflowStep step : rows) {
            List<BaobabWorkflows.Decision> decisions = byStep.getOrDefault(step.getName(), List.of()).stream()
                    .map(d -> new BaobabWorkflows.Decision(d.getCompletedBy(), names.get(d.getCompletedBy()), d.getAction(), d.getDecision(),
                            d.getReason(), d.getActedAt(), d.getActedBy() == null ? null : names.getOrDefault(d.getActedBy(), d.getActedBy()))).toList();
            result.add(new BaobabWorkflows.Step(step.getName(), step.getState(), step.getRound(), step.getRevision(), step.getStatus(), step.getOutcome(),
                    step.getEnteredAt(), step.getClosedAt(), decisions));
        }
        return new BaobabWorkflows.Journey(result, more);
    }

    /** Display names of the people on a journey page, in one query; people without one are left out. */
    private Map<String, String> displayNames(java.util.Set<String> emails) {
        if (emails.isEmpty()) return Map.of();
        List<BaobabDocument> users = com.baobab.core.security.TenantContext.callAs(
                com.baobab.core.security.TenantContext.system(com.baobab.core.security.TenantContext.requireTenantId()),
                () -> documents.getList(com.baobab.core.utils.BaobabConstants.Resources.USER,
                        List.of(new FilterCriterion("email", SqlFilterOperator.IN, List.copyOf(emails))), emails.size(), 0));
        Map<String, String> names = new java.util.HashMap<>();
        for (BaobabDocument user : users) {
            Object email = user.fieldValue("email");
            Object name = user.fieldValue("display_name");
            if (email != null && name != null && !name.toString().isBlank()) names.put(email.toString(), name.toString());
        }
        return names;
    }

    List<BaobabWorkflows.Task> pending(BaobabWorkflows.Pending query) {
        int limit = Math.max(1, Math.min(100, query.limit()));
        List<BaobabWorkflows.Task> tasks = eligible(query.documentType(), query.overdueOnly(), query.state(), query.search(),
                Math.max(0, query.offset()) + limit).tasks();
        return tasks.subList(Math.min(tasks.size(), Math.max(0, query.offset())), tasks.size());
    }

    /**
     * The current user's decisions, newest first. One query for the page and one per document type for its records;
     * a record they can no longer read is left out, so the page may hold fewer rows than asked for.
     */
    List<BaobabWorkflows.Done> decided(int limit, int offset) {
        String email = steps.me().map(WorkflowSteps.Me::email).orElse(null);
        if (email == null) return List.of();
        List<WorkflowAction> rows = store.decidedBy(email, Math.max(1, Math.min(100, limit)), Math.max(0, offset));
        Map<String, Map<String, BaobabDocument>> records = new LinkedHashMap<>();
        rows.stream().collect(Collectors.groupingBy(WorkflowAction::getReferenceType,
                Collectors.mapping(WorkflowAction::getReferenceName, Collectors.toSet())))
                .forEach((type, names) -> records.put(type, index(documents.getList(type,
                        List.of(new FilterCriterion("name", SqlFilterOperator.IN, List.copyOf(names))), names.size(), 0), BaobabDocument::getName)));
        List<BaobabWorkflows.Done> done = new ArrayList<>();
        for (WorkflowAction row : rows) {
            BaobabDocument record = records.getOrDefault(row.getReferenceType(), Map.of()).get(row.getReferenceName());
            if (record == null || !access.allows(row.getReferenceType(), BaobabRecordAccess.READ, record)) continue;
            String title = RecordTitle.of(registry.getRequired(row.getReferenceType()), policies.beforeResponse(row.getReferenceType(), documents.toDocumentMap(row.getReferenceType(), record)));
            done.add(new BaobabWorkflows.Done(row.getReferenceType(), record.getName(), title, row.getCurrentState(), row.getAction(),
                    row.getDecision(), row.getReason(), row.getActedAt()));
        }
        return done;
    }

    private WorkflowChanges changes;
    /**
     * Each person's My approvals count, keyed by the workspace's workflow change counts, so the badge is counted once
     * per change and is fresh on every server at once. The half minute catches what the counts cannot see, such as a
     * new role or a change in an app's organization data.
     */
    private final com.github.benmanes.caffeine.cache.Cache<String, BaobabWorkflows.Count> counts = com.github.benmanes.caffeine.cache.Caffeine
            .newBuilder().expireAfterWrite(java.time.Duration.ofSeconds(30)).maximumSize(10_000).build();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void changes(WorkflowChanges changes) {
        this.changes = changes;
    }

    BaobabWorkflows.Count pendingCount() {
        String generation = changes == null ? null : changes.both();
        var signedIn = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (generation == null || signedIn == null) return countPending();
        return counts.get(com.baobab.core.security.TenantContext.requireTenantId() + "|" + signedIn.getName() + "|" + generation, ignored -> countPending());
    }

    private BaobabWorkflows.Count countPending() {
        Found found = eligible(null, false, null, null, COUNT);
        return new BaobabWorkflows.Count(found.tasks().size(), found.more());
    }

    /** Tasks found, and whether there may be more than were looked at. */
    private record Found(List<BaobabWorkflows.Task> tasks, boolean more) {}

    /**
     * Up to {@code wanted} tasks the person may act on now, oldest first. Reads the open steps of their groups a chunk
     * at a time and keeps going until it has enough or has read {@link #SCAN} rows, so old steps they may no longer act
     * on never hide newer ones.
     */
    private Found eligible(String documentType, boolean overdueOnly, String state, String search, int wanted) {
        Optional<WorkflowSteps.Me> me = steps.me();
        if (me.isEmpty()) return new Found(List.of(), false);
        List<String> keys = new ArrayList<>(people.poolKeys(me.get().email(), me.get().roles()));
        Map<String, java.util.Set<String>> roles = new java.util.HashMap<>();
        for (WorkflowDelegations.Active delegation : delegations.forDelegate(me.get().email(), documentType))
            for (String key : delegations.delegatorKeys(delegation, roles)) if (!keys.contains(key)) keys.add(key);
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<BaobabWorkflows.Task> tasks = new ArrayList<>();
        for (int offset = 0; offset < SCAN; offset += CHUNK) {
            List<WorkflowStepPool> rows = store.openPools(keys, documentType, overdueOnly, state, CHUNK, offset);
            Map<String, WorkflowStepPool> candidates = new LinkedHashMap<>();
            for (WorkflowStepPool pool : rows) if (seen.add(pool.getStep())) candidates.put(pool.getStep(), pool);
            tasks.addAll(actionable(candidates, me, search, wanted - tasks.size()));
            if (tasks.size() >= wanted) return new Found(tasks, true);
            if (rows.size() < CHUNK) return new Found(tasks, false);
        }
        return new Found(tasks, true);
    }

    /** Of these candidate steps, up to {@code wanted} the person may act on now; batched reads per document type. */
    private List<BaobabWorkflows.Task> actionable(Map<String, WorkflowStepPool> candidates, Optional<WorkflowSteps.Me> me, String search, int wanted) {
        String text = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        if (candidates.isEmpty() || wanted <= 0) return List.of();

        Map<String, WorkflowStep> stepsByName = index(store.steps(candidates.keySet()), WorkflowStep::getName);
        Map<String, WorkflowInstance> instances = index(store.instances(stepsByName.values().stream().map(WorkflowStep::getInstance).toList()),
                WorkflowInstance::getName);
        Map<String, List<WorkflowAction>> decisions = store.decisions(candidates.keySet()).stream()
                .collect(Collectors.groupingBy(WorkflowAction::getStep));
        Map<String, Map<String, BaobabDocument>> records = new LinkedHashMap<>();
        candidates.values().stream().collect(Collectors.groupingBy(WorkflowStepPool::getReferenceType,
                Collectors.mapping(WorkflowStepPool::getReferenceName, Collectors.toList())))
                .forEach((type, names) -> records.put(type, index(documents.getList(type,
                        List.of(new FilterCriterion("name", SqlFilterOperator.IN, names)), names.size(), 0), BaobabDocument::getName)));

        List<BaobabWorkflows.Task> tasks = new ArrayList<>();
        Instant now = Instant.now();
        for (WorkflowStepPool pool : candidates.values()) {
            WorkflowStep step = stepsByName.get(pool.getStep());
            WorkflowInstance instance = step == null ? null : instances.get(step.getInstance());
            BaobabDocument record = records.getOrDefault(pool.getReferenceType(), Map.of()).get(pool.getReferenceName());
            if (step == null || instance == null || record == null || !step.getName().equals(instance.getCurrentStep())) continue;
            if (!access.allows(pool.getReferenceType(), BaobabRecordAccess.READ, record)) continue;
            // Search first: a request that does not match costs no approver checks.
            Map<String, Object> values = documents.toDocumentMap(pool.getReferenceType(), record);
            String title = RecordTitle.of(registry.getRequired(pool.getReferenceType()), policies.beforeResponse(pool.getReferenceType(), new LinkedHashMap<>(values)));
            if (!text.isEmpty() && !title.toLowerCase(java.util.Locale.ROOT).contains(text)
                    && !record.getName().toLowerCase(java.util.Locale.ROOT).contains(text)) continue;
            WorkflowSteps.Situation situation;
            try {
                situation = steps.situation(instance, catalog.version(instance.getWorkflow()), record, step,
                        decisions.getOrDefault(step.getName(), List.of()), me);
            } catch (BaobabWorkflowException broken) {
                continue;
            }
            if (situation.actions().isEmpty()) continue;
            WorkflowDefinition definition = catalog.version(instance.getWorkflow());
            String approve = situation.actions().stream()
                    .filter(action -> definition.decision(step.getState(), action) == WorkflowDefinition.Decision.APPROVE).findFirst().orElse(null);
            tasks.add(new BaobabWorkflows.Task(pool.getReferenceType(), record.getName(), title, step.getState(), step.getRound(), step.getEnteredAt(),
                    step.getDueAt(), step.getDueAt() != null && step.getDueAt().isBefore(now), step.getName(), approve,
                    summary(pool.getReferenceType(), values)));
            if (tasks.size() >= wanted) break;
        }
        return withLinkTitles(tasks);
    }

    /** Field types that read well in one short line; long text, tables and files are left out of a summary. */
    private static final java.util.Set<com.baobab.core.metadata.BFieldType> SHORT = java.util.EnumSet.of(com.baobab.core.metadata.BFieldType.DATA,
            com.baobab.core.metadata.BFieldType.SELECT, com.baobab.core.metadata.BFieldType.INT, com.baobab.core.metadata.BFieldType.FLOAT,
            com.baobab.core.metadata.BFieldType.CURRENCY, com.baobab.core.metadata.BFieldType.DATE, com.baobab.core.metadata.BFieldType.DATETIME,
            com.baobab.core.metadata.BFieldType.LINK, com.baobab.core.metadata.BFieldType.CHECK, com.baobab.core.metadata.BFieldType.BOOLEAN);

    /**
     * Up to three of the document's list columns, label to value, as the field policies let this user see them. Hidden
     * and protected fields are never sent.
     */
    private Map<String, Object> summary(String documentType, Map<String, Object> values) {
        com.baobab.core.metadata.BResourceDefinition definition = registry.getRequired(documentType);
        java.util.Set<String> unreadable = new java.util.HashSet<>(policies.unreadableFields(definition));
        // The row already says where the request is.
        catalog.forDocument(documentType).ifPresent(published -> unreadable.add(published.definition().stateField()));
        Map<String, Object> shown = policies.beforeResponse(documentType, new LinkedHashMap<>(values));
        Map<String, Object> summary = new LinkedHashMap<>();
        // The document's list columns, or its first short fields when it has none, so a row is never only an id.
        boolean listed = definition.fields().stream().anyMatch(field -> field.inListView()
                && !unreadable.contains(field.fieldname()) && SHORT.contains(field.fieldtype()));
        for (com.baobab.core.metadata.BFieldDefinition field : definition.fields()) {
            if (summary.size() >= 3) break;
            if ((listed && !field.inListView()) || unreadable.contains(field.fieldname()) || !SHORT.contains(field.fieldtype())) continue;
            Object value = shown.get(field.fieldname());
            if (value != null && !String.valueOf(value).isBlank())
                summary.put(field.label() == null || field.label().isBlank() ? field.fieldname() : field.label(),
                        field.fieldtype() == com.baobab.core.metadata.BFieldType.LINK ? new LinkValue(field.options(), String.valueOf(value)) : value);
        }
        return summary;
    }

    /** A Link in a summary, until its title is known. */
    private record LinkValue(String target, String id) {}

    /**
     * Links in the summaries as the linked records' titles ("Harare Branch", not an id), read as this user may, one
     * query per linked type for the whole page. A linked record they can't read is left out.
     */
    private List<BaobabWorkflows.Task> withLinkTitles(List<BaobabWorkflows.Task> tasks) {
        Map<String, java.util.Set<java.util.UUID>> wanted = new java.util.HashMap<>();
        for (BaobabWorkflows.Task task : tasks)
            for (Object value : task.summary().values())
                if (value instanceof LinkValue link && link.target() != null) {
                    java.util.UUID id = com.baobab.core.utils.BaobabUuidUtils.parseUuid(link.id()).orElse(null);
                    if (id != null) wanted.computeIfAbsent(link.target(), target -> new java.util.HashSet<>()).add(id);
                }
        Map<String, Map<String, String>> titles = new java.util.HashMap<>();
        wanted.forEach((target, ids) -> registry.find(target).ifPresent(definition -> {
            Map<String, String> found = new java.util.HashMap<>();
            try {
                readable.of(target).load(ids).forEach((id, payload) -> found.put(id.toString(), RecordTitle.of(definition, payload)));
            } catch (com.baobab.core.exception.BaobabPermissionDeniedException mayNotRead) {
                // The approver may not read the linked type: that value is left out and the rest of the list still shows.
            }
            titles.put(target, found);
        }));
        List<BaobabWorkflows.Task> named = new ArrayList<>(tasks.size());
        for (BaobabWorkflows.Task task : tasks) {
            Map<String, Object> summary = new LinkedHashMap<>();
            task.summary().forEach((label, value) -> {
                if (!(value instanceof LinkValue link)) { summary.put(label, value); return; }
                boolean isId = com.baobab.core.utils.BaobabUuidUtils.parseUuid(link.id()).isPresent();
                String title = titles.getOrDefault(link.target(), Map.of()).get(link.id());
                if (title != null) summary.put(label, title);
                else if (!isId) summary.put(label, link.id());
            });
            named.add(new BaobabWorkflows.Task(task.documentType(), task.name(), task.title(), task.state(), task.round(), task.entered(),
                    task.due(), task.overdue(), task.step(), task.approve(), summary));
        }
        return named;
    }

    /** Most open steps the "nobody can decide" list looks at in one request. */
    static final int STAFF_SCAN = 500;

    /** Open requests of the types the user manages workflows for, filtered by problem; see {@link BaobabWorkflows#requests}. */
    List<BaobabWorkflows.Request> requests(BaobabWorkflows.Requests query) {
        int limit = Math.max(1, Math.min(100, query.limit()));
        int skip = Math.max(0, query.offset());
        List<String> types = store.typesWithOpenSteps().stream()
                .filter(type -> query.documentType() == null || query.documentType().isBlank() || type.equals(query.documentType()))
                .filter(type -> security.hasDocumentPermission(type, WorkflowSetup.ACTION)).toList();
        if (types.isEmpty()) return List.of();
        BaobabWorkflows.Problem problem = query.problem() == null ? BaobabWorkflows.Problem.ALL : query.problem();
        boolean held = problem == BaobabWorkflows.Problem.HELD;
        boolean overdue = problem == BaobabWorkflows.Problem.OVERDUE;
        int scan = problem == BaobabWorkflows.Problem.NO_APPROVER ? STAFF_SCAN : SCAN;
        List<BaobabWorkflows.Request> found = new ArrayList<>();
        Instant now = Instant.now();
        for (int offset = 0; offset < scan && found.size() < skip + limit; offset += CHUNK) {
            List<WorkflowStep> rows = store.openSteps(types, held, overdue, CHUNK, offset);
            Map<String, WorkflowInstance> instances = index(store.instances(rows.stream().map(WorkflowStep::getInstance).toList()), WorkflowInstance::getName);
            Map<String, Map<String, BaobabDocument>> records = new LinkedHashMap<>();
            rows.stream().collect(Collectors.groupingBy(WorkflowStep::getReferenceType, Collectors.mapping(WorkflowStep::getReferenceName, Collectors.toList())))
                    .forEach((type, names) -> records.put(type, index(documents.getList(type,
                            List.of(new FilterCriterion("name", SqlFilterOperator.IN, names)), names.size(), 0), BaobabDocument::getName)));
            boolean staffing = problem == BaobabWorkflows.Problem.NO_APPROVER || problem == BaobabWorkflows.Problem.ALL;
            Map<String, List<WorkflowAction>> decisions = staffing
                    ? store.decisions(rows.stream().map(WorkflowStep::getName).toList()).stream().collect(Collectors.groupingBy(WorkflowAction::getStep))
                    : Map.of();
            for (WorkflowStep step : rows) {
                WorkflowInstance instance = instances.get(step.getInstance());
                BaobabDocument record = records.getOrDefault(step.getReferenceType(), Map.of()).get(step.getReferenceName());
                if (instance == null || record == null || !step.getName().equals(instance.getCurrentStep())) continue;
                if (!access.allows(step.getReferenceType(), BaobabRecordAccess.READ, record)) continue;
                WorkflowDefinition.State state;
                try {
                    state = catalog.version(instance.getWorkflow()).requireState(step.getState());
                } catch (BaobabWorkflowException broken) {
                    continue;
                }
                if (problem == BaobabWorkflows.Problem.WITH_MAKER && state.kind() != WorkflowDefinition.Kind.CORRECTIONS) continue;
                boolean nobody = staffing && step.getHeldSince() == null
                        && steps.nobodyCanDecide(state, step, record, decisions.getOrDefault(step.getName(), List.of()));
                if (problem == BaobabWorkflows.Problem.NO_APPROVER && !nobody) continue;
                String waiting = switch (state.kind()) {
                    case REVIEW -> describe(state.approvers(), step.getReferenceType());
                    case DRAFT, CORRECTIONS -> instance.getMaker() == null ? "the person who started it" : names.userName(instance.getMaker());
                    case FINAL -> "";
                };
                String title = RecordTitle.of(registry.getRequired(step.getReferenceType()), policies.beforeResponse(step.getReferenceType(), documents.toDocumentMap(step.getReferenceType(), record)));
                found.add(new BaobabWorkflows.Request(step.getReferenceType(), record.getName(), title, step.getState(), WorkflowEngine.kind(state),
                        instance.getMaker(), step.getEnteredAt(), step.getDueAt(), step.getDueAt() != null && step.getDueAt().isBefore(now),
                        step.getHeldSince() == null ? null : (step.getHeldReason() == null ? "" : step.getHeldReason()), waiting, nobody));
                if (found.size() >= skip + limit) break;
            }
            if (rows.size() < CHUNK) break;
        }
        return found.subList(Math.min(found.size(), skip), found.size());
    }

    /** The path a record with these values would take; app conditions run on an unsaved copy and are noted if they cannot. */
    BaobabWorkflows.Route preview(String documentType, Map<String, Object> values) {
        if (!com.baobab.core.Baobab.can(documentType, "READ"))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NO_WORKFLOW, documentType + " has no workflow.");
        WorkflowDefinition definition = catalog.forDocument(documentType).map(WorkflowCatalog.Published::definition)
                .orElseThrow(() -> new BaobabWorkflowException(BaobabWorkflowException.Reason.NO_WORKFLOW, documentType + " has no workflow."));
        return preview(definition, documentType, values);
    }

    /** The path a record with these values would take through any definition, such as a draft not yet published. */
    BaobabWorkflows.Route preview(WorkflowDefinition definition, String documentType, Map<String, Object> values) {
        BaobabDocument draft = documents.hydrateDocument(documentType, new GenericDocument(), values == null ? Map.of() : values);
        List<BaobabWorkflows.RouteStep> route = new ArrayList<>();
        WorkflowDefinition.State state = definition.first();
        for (int guard = 0; guard < definition.states().size() + 1; guard++) {
            String note = null;
            String action = forward(definition, state);
            WorkflowDefinition.State next = null;
            if (!state.isFinal() && action != null) {
                for (WorkflowDefinition.Transition move : definition.moves(state.name(), action)) {
                    if (!move.conditional()) { next = definition.requireState(move.to()); break; }
                    if (move.whenRule() != null) {
                        try {
                            if (catalog.condition(move.whenRule()).orElseThrow().test(draft)) { next = definition.requireState(move.to()); break; }
                        } catch (RuntimeException cannot) {
                            note = "Depends on the app rule \"" + move.whenRule() + "\"; shown without it.";
                        }
                    } else if (BaobabConditions.matches(move.when(), draft)) {
                        next = definition.requireState(move.to());
                        break;
                    }
                }
            }
            route.add(new BaobabWorkflows.RouteStep(state.name(), WorkflowEngine.kind(state), describe(state.approvers(), documentType), due(state.due()), note));
            if (next == null) break;
            state = next;
        }
        return new BaobabWorkflows.Route(definition.name(), route);
    }

    /** The action that moves a record forward from a state: the maker's first move, or the approvers' approval. */
    private static String forward(WorkflowDefinition definition, WorkflowDefinition.State state) {
        for (String action : definition.actions(state.name())) {
            WorkflowDefinition.Decision decision = definition.decision(state.name(), action);
            if (decision == WorkflowDefinition.Decision.MOVE || decision == WorkflowDefinition.Decision.APPROVE) return action;
        }
        return null;
    }

    String describe(Gate gate) {
        return describe(gate, null);
    }

    /** As {@link #describe(Gate)}, naming rule choices and fields as they read on this document type. */
    String describe(Gate gate, String documentType) {
        if (gate == null) return "";
        return switch (gate) {
            case Gate.Leaf leaf -> names.describe(leaf, documentType) + (leaf.scope() == null ? "" : " (" + catalog.scopeLabel(leaf.scope()) + ")");
            case Gate.AllOf all -> all.gates().stream().map(part -> describe(part, documentType)).collect(Collectors.joining(" and "));
            case Gate.AnyOf any -> "either " + any.gates().stream().map(part -> describe(part, documentType)).collect(Collectors.joining(" or "));
        };
    }

    private static String due(Duration due) {
        if (due == null) return null;
        if (due.toDays() > 0 && due.toHours() % 24 == 0) return due.toDays() + "d";
        if (due.toHours() > 0 && due.toMinutes() % 60 == 0) return due.toHours() + "h";
        return due.toMinutes() + "m";
    }

    private static <T> Map<String, T> index(List<? extends T> rows, Function<T, String> key) {
        Map<String, T> map = new LinkedHashMap<>();
        for (T row : rows) map.put(key.apply(row), row);
        return map;
    }
}

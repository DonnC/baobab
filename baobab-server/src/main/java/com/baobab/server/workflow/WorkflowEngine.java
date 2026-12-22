package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.WorkflowAction;
import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.document.WorkflowStep;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabRecordSharing;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConditions;
import com.baobab.core.workflow.BaobabWorkflows;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.GateEvaluator;
import com.baobab.core.workflow.WorkflowDefinition;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Moves records through their workflows. {@link #act} is the only way a record's workflow state changes: it runs in
 * one transaction holding the instance's row, checks the person may act, counts the decision, and moves the record
 * when the state's approvers are met. Reads (journey, My approvals, preview) live in {@link WorkflowQueries}.
 */
@Service
@Slf4j
public class WorkflowEngine implements BaobabWorkflows {
    static final int MAX_BULK = 100;
    private static final int MAX_REASON = 2000;

    /** Set while the engine itself writes a record, so the save guard lets the state field change. */
    static final ThreadLocal<Boolean> WRITING = ThreadLocal.withInitial(() -> false);

    private final WorkflowCatalog catalog;
    private final WorkflowStore store;
    private final WorkflowPeople people;
    private final WorkflowSteps steps;
    private final WorkflowQueries queries;
    private final GenericDocumentService documents;
    private final BaobabRecordAccess access;
    private final BaobabRecordSharing sharing;
    private final BResourceRegistry registry;
    private final HookManager hooks;
    private final TransactionTemplate transaction;
    private final TransactionTemplate eachOnItsOwn;

    public WorkflowEngine(WorkflowCatalog catalog, WorkflowStore store, WorkflowPeople people, WorkflowSteps steps, WorkflowQueries queries,
            GenericDocumentService documents, BaobabRecordAccess access, BaobabRecordSharing sharing, BResourceRegistry registry,
            HookManager hooks, PlatformTransactionManager transactions) {
        this.catalog = catalog;
        this.store = store;
        this.people = people;
        this.steps = steps;
        this.queries = queries;
        this.documents = documents;
        this.access = access;
        this.sharing = sharing;
        this.registry = registry;
        this.hooks = hooks;
        this.transaction = new TransactionTemplate(transactions);
        this.eachOnItsOwn = new TransactionTemplate(transactions);
        this.eachOnItsOwn.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ---------------------------------------------------------------- start

    /** Gives a new record its workflow, in the transaction that created it. Called by {@link WorkflowGuard}. */
    void start(String documentType, BaobabDocument record) {
        Optional<WorkflowCatalog.Published> published = catalog.forDocument(documentType);
        if (published.isEmpty() || record.getId() == null) return;
        WorkflowDefinition definition = published.get().definition();
        if (!BaobabConditions.matches(definition.appliesWhen(), record)) return;
        if (store.instance(documentType, record.getId().toString()).isPresent()) return;
        WorkflowInstance instance = new WorkflowInstance();
        instance.setReferenceType(documentType);
        instance.setReferenceId(record.getId().toString());
        instance.setReferenceName(record.getName());
        instance.setWorkflow(published.get().record());
        instance.setWorkflowName(definition.name());
        instance.setWorkflowVersion(published.get().version());
        instance.setState(definition.first().name());
        instance.setStateKind(kind(definition.first()));
        instance.setStatus(WorkflowInstance.ACTIVE);
        instance.setRound(1);
        instance.setRevision(1);
        instance.setMaker(steps.me().map(WorkflowSteps.Me::email).orElseGet(() -> text(record.fieldValue("owner"))));
        instance.setStartedAt(Instant.now());
        instance = store.insert(instance);
        WorkflowStep step = steps.open(instance, definition, definition.first(), record);
        instance.setCurrentStep(step.getName());
        store.save(instance);
        if (definition.visibility() == WorkflowDefinition.Visibility.EVERYONE_IN_WORKFLOW) shareWithEveryone(documentType, record, definition);
    }

    /** The state field's value for a record about to be created, if its document has a workflow that applies. */
    Optional<String> firstState(String documentType, BaobabDocument record) {
        return catalog.forDocument(documentType).map(WorkflowCatalog.Published::definition)
                .filter(definition -> BaobabConditions.matches(definition.appliesWhen(), record))
                .map(definition -> definition.first().name());
    }

    // ---------------------------------------------------------------- status

    @Override
    public Optional<Status> status(String documentType, String name) {
        BaobabDocument record = steps.readable(documentType, name);
        return store.instance(documentType, record.getId().toString()).map(instance -> {
            WorkflowDefinition definition = catalog.version(instance.getWorkflow());
            WorkflowSteps.Situation now = steps.situation(instance, definition, record);
            return steps.status(instance, definition, now, record);
        });
    }

    // ---------------------------------------------------------------- act

    @Override
    public Result act(String documentType, String name, String action, Act act) {
        return Objects.requireNonNull(transaction.execute(status -> decide(documentType, name, action, act)));
    }

    @Override
    public List<Result> actMany(String documentType, List<String> names, String action, Act act) {
        if (names.size() > MAX_BULK)
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED, "Choose at most " + MAX_BULK + " records at a time.");
        List<Result> results = new ArrayList<>();
        for (String name : new LinkedHashSet<>(names)) {
            try {
                Act each = act.key() == null ? act : act.key(act.key() + ":" + name);
                results.add(Objects.requireNonNull(eachOnItsOwn.execute(status -> decide(documentType, name, action, new Act(each.reason(), null, each.key())))));
            } catch (BaobabException refused) {
                results.add(new Result(documentType, name, action, false, false, "", refused.getErrorCode(), refused.getMessage()));
            }
        }
        return results;
    }

    private Result decide(String documentType, String name, String action, Act act) {
        if (act.key() != null && !act.key().isBlank()) {
            Optional<WorkflowAction> done = store.byKey(act.key().trim());
            if (done.isPresent()) {
                WorkflowAction first = done.get();
                String state = store.instance(first.getReferenceType(), first.getReferenceId()).map(WorkflowInstance::getState).orElse("");
                return new Result(first.getReferenceType(), first.getReferenceName(), first.getAction(), true, first.getNextState() != null, state,
                        null, "Already done.");
            }
        }
        BaobabDocument record = steps.readable(documentType, name);
        WorkflowInstance found = store.instance(documentType, record.getId().toString())
                .orElseThrow(() -> new BaobabWorkflowException(BaobabWorkflowException.Reason.NO_WORKFLOW, name + " has no workflow."));
        store.lock(found);
        WorkflowInstance instance = store.reload(found);
        if (WorkflowInstance.DONE.equals(instance.getStatus()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.STALE, name + " is already " + instance.getState() + ".");
        if (act.expectedStep() != null && !act.expectedStep().equals(instance.getCurrentStep()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.STALE, "This request moved on since you opened it. Reload to continue.");
        WorkflowDefinition definition = catalog.version(instance.getWorkflow());
        WorkflowDefinition.State state = definition.requireState(instance.getState());
        List<WorkflowDefinition.Transition> moves = definition.moves(state.name(), action);
        if (moves.isEmpty())
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.UNKNOWN_ACTION, "\"" + action + "\" is not an action at " + state.name() + ".");

        WorkflowSteps.Situation now = steps.situation(instance, definition, record);
        if (!now.actions().contains(action))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, now.why() == null ? "You cannot take this action now." : now.why());
        WorkflowDefinition.Decision decision = definition.decision(state.name(), action);
        String reason = act.reason() == null ? null : act.reason().trim();
        if (reason != null && reason.length() > MAX_REASON) reason = reason.substring(0, MAX_REASON);
        if (moves.getFirst().reason() && (reason == null || reason.isEmpty()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.REASON_REQUIRED, "Give a reason to " + action.toLowerCase() + ".");

        WorkflowAction taken = steps.record(instance, now, record, action, decision, reason, act.key());
        GateEvaluator.Outcome outcome = switch (decision) {
            case MOVE, RETURN -> GateEvaluator.Outcome.SATISFIED;
            case APPROVE, REJECT -> steps.situation(instance, definition, record).evaluation().outcome();
        };
        boolean moving = decision == WorkflowDefinition.Decision.REJECT ? outcome == GateEvaluator.Outcome.FAILED : outcome == GateEvaluator.Outcome.SATISFIED;
        if (!moving) return new Result(documentType, record.getName(), action, true, false, state.name(), null, "Counted. Still waiting for the others.");

        WorkflowDefinition.Transition move = pick(moves, record);
        if (move.check() != null) runCheck(move.check(), record, action);
        String target = moveTo(instance, definition, state, move, decision, record);
        taken.setNextState(target);
        store.save(taken);
        return new Result(documentType, record.getName(), action, true, true, target, null, "Moved to " + target + ".");
    }

    /** Applies a move: closes the step, opens the next one (or finishes), and writes the state on the record. */
    private String moveTo(WorkflowInstance instance, WorkflowDefinition definition, WorkflowDefinition.State from,
            WorkflowDefinition.Transition move, WorkflowDefinition.Decision decision, BaobabDocument record) {
        String target = move.to();
        String returnTo = instance.getReturnTo();
        if (returnTo != null && (decision == WorkflowDefinition.Decision.APPROVE || decision == WorkflowDefinition.Decision.MOVE) && !steps.materialChanged(instance, definition, record))
            target = returnTo;
        instance.setReturnTo(null);
        instance.setMaterialSnapshot(null);
        if (decision == WorkflowDefinition.Decision.RETURN) {
            instance.setRound(instance.getRound() + 1);
            if (move.then() == WorkflowDefinition.Then.BACK_TO_RETURNER) {
                instance.setReturnTo(from.name());
                instance.setMaterialSnapshot(steps.materialValues(definition, record));
            }
        }
        if (from.kind() == WorkflowDefinition.Kind.CORRECTIONS) instance.setRevision(instance.getRevision() + 1);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("document_type", instance.getReferenceType());
        metadata.put("workflow", definition.name());
        metadata.put("workflow_from", from.name());
        metadata.put("workflow_to", target);
        metadata.put("workflow_action", move.action());
        metadata.put("workflow_decision", decision.name().toLowerCase());
        hooks.fire(instance.getReferenceType(), HookEvent.WORKFLOW_TRANSITION, record, HookContext.fromTenantContext(record, null, HookEvent.WORKFLOW_TRANSITION, metadata));

        WorkflowDefinition.State next = definition.requireState(target);
        steps.close(instance.getCurrentStep(), decision.name().toLowerCase());
        instance.setState(next.name());
        instance.setStateKind(kind(next));
        if (next.isFinal()) {
            instance.setStatus(WorkflowInstance.DONE);
            instance.setOutcome(next.outcome());
            instance.setFinishedAt(Instant.now());
            instance.setCurrentStep(null);
        } else {
            WorkflowStep step = steps.open(instance, definition, next, record);
            instance.setCurrentStep(step.getName());
            if (definition.visibility() == WorkflowDefinition.Visibility.PARTICIPANTS || !next.editable().isEmpty())
                shareWithStep(instance.getReferenceType(), record, step, !next.editable().isEmpty());
        }
        store.save(instance);
        writeState(instance.getReferenceType(), record, definition, next.name());
        hooks.fire(instance.getReferenceType(), HookEvent.WORKFLOW_TRANSITIONED, record, HookContext.fromTenantContext(record, null, HookEvent.WORKFLOW_TRANSITIONED, metadata));
        return next.name();
    }

    private WorkflowDefinition.Transition pick(List<WorkflowDefinition.Transition> moves, BaobabDocument record) {
        for (WorkflowDefinition.Transition move : moves) {
            if (!move.conditional()) return move;
            if (move.whenRule() != null) {
                try {
                    if (catalog.condition(move.whenRule()).orElseThrow().test(record)) return move;
                } catch (RuntimeException failure) {
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP,
                            "The condition \"" + move.whenRule() + "\" failed, so nothing moved: " + failure.getMessage(), List.of(), failure);
                }
            } else if (BaobabConditions.matches(move.when(), record)) {
                return move;
            }
        }
        throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, "No route matched.");
    }

    private void runCheck(String name, BaobabDocument record, String action) {
        try {
            catalog.check(name).orElseThrow().check(record, action);
        } catch (BaobabException refused) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED, refused.getMessage(), List.of(), refused);
        }
    }

    /** Writes the state into the record's state field, if its document has one, through the normal save. */
    private void writeState(String documentType, BaobabDocument record, WorkflowDefinition definition, String state) {
        if (!registry.getRequired(documentType).fieldMap().containsKey(definition.stateField())) return;
        BaobabDocument fresh = documents.getDocument(documentType, record.getName()).orElse(record);
        documents.applyInput(documentType, fresh, Map.of(definition.stateField(), state));
        WRITING.set(true);
        try {
            TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()), () -> documents.save(fresh));
        } finally {
            WRITING.set(false);
        }
    }

    // ---------------------------------------------------------------- sharing

    /** Reviewers may read the request; at a step that opens fields to them they may also save it, and the guard keeps them to those fields. */
    private void shareWithStep(String documentType, BaobabDocument record, WorkflowStep step, boolean edit) {
        if (!registry.getRequired(documentType).shareable()) return;
        for (String key : steps.poolKeys(step.getName())) share(record, key, edit);
    }

    private void shareWithEveryone(String documentType, BaobabDocument record, WorkflowDefinition definition) {
        if (!registry.getRequired(documentType).shareable()) return;
        Set<String> keys = new LinkedHashSet<>();
        for (WorkflowDefinition.State state : definition.states())
            if (state.approvers() != null) for (Gate.Leaf leaf : state.approvers().leaves())
                if (leaf.pool() == Gate.Pool.ROLE || leaf.pool() == Gate.Pool.USER) keys.add(leaf.poolKey());
        keys.forEach(key -> share(record, key, false));
    }

    private void share(BaobabDocument record, String key, boolean edit) {
        String value = key.substring(key.indexOf(':') + 1);
        RecordGrant who = key.startsWith("role:") ? RecordGrant.role(value) : RecordGrant.user(value);
        RecordGrant grant = edit ? who.edit() : who;
        try {
            TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()),
                    () -> sharing.share(record, grant.because("Workflow approver")));
        } catch (BaobabException skipped) {
            log.warn("Workflow share of {} with {} skipped: {}", record.getName(), key, skipped.getMessage());
        }
    }

    // ---------------------------------------------------------------- reads

    @Override
    public Journey journey(String documentType, String name, int page) {
        return queries.journey(documentType, name, page);
    }

    @Override
    public Route preview(String documentType, Map<String, Object> values) {
        return queries.preview(documentType, values);
    }

    @Override
    public List<Task> pending(Pending query) {
        return queries.pending(query);
    }

    @Override
    public long pendingCount() {
        return queries.pendingCount();
    }

    @Override
    public List<BaobabWorkflows.Done> decided(int limit, int offset) {
        return queries.decided(limit, offset);
    }

    @Override
    public Optional<WorkflowDefinition> definition(String documentType) {
        return catalog.forDocument(documentType).map(WorkflowCatalog.Published::definition);
    }

    @Override
    public List<String> validate(JsonNode file) {
        return catalog.validate(file);
    }

    static String kind(WorkflowDefinition.State state) {
        return state.kind().name().toLowerCase();
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}

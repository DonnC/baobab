package com.baobab.server.workflow;

import com.baobab.core.service.BaobabFinalDocuments;
import com.baobab.core.utils.BaobabConstants;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.WorkflowAction;
import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.document.WorkflowStep;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.document.Stage;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.security.BaobabSecurityService;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
    private static final Logger failures = LoggerFactory.getLogger(WorkflowEngine.class);

    /**
     * The message for an app rule that threw: what failed, in words a person may see. The exception itself, which may
     * hold internal details, goes to the server log only.
     */
    static String failed(RuntimeException failure, String what) {
        failures.warn("{}", what, failure);
        return what + " Tell an administrator; the server log has the details.";
    }

    /** The one record the engine is writing its state into, as "type:id"; the guard lets only that save through. */
    static final ThreadLocal<String> WRITING = new ThreadLocal<>();

    static String writingKey(String documentType, Object id) {
        return documentType + ":" + id;
    }

    static boolean writing(String documentType, BaobabDocument record) {
        return record.getId() != null && writingKey(documentType, record.getId()).equals(WRITING.get());
    }

    private final WorkflowCatalog catalog;
    private final WorkflowNames names;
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
    private final WorkflowNotices notices;
    private final WorkflowDelegations delegations;
    private final BaobabSecurityService security;

    public WorkflowEngine(WorkflowCatalog catalog, WorkflowStore store, WorkflowPeople people, WorkflowSteps steps, WorkflowQueries queries,
            GenericDocumentService documents, BaobabRecordAccess access, BaobabRecordSharing sharing, BResourceRegistry registry,
            HookManager hooks, PlatformTransactionManager transactions, WorkflowNotices notices, WorkflowDelegations delegations,
            BaobabSecurityService security, WorkflowNames names) {
        this.names = names;
        this.notices = notices;
        this.delegations = delegations;
        this.security = security;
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
        // The person who created the record, also when it joins later; whoever happens to open it is not its maker.
        String owner = WorkflowPeople.normal(text(record.fieldValue("owner")));
        instance.setMaker(owner.contains("@") ? owner : steps.me().map(WorkflowSteps.Me::email).orElse(owner));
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
        return joined(documentType, record).map(instance -> {
            WorkflowDefinition definition = catalog.version(instance.getWorkflow());
            WorkflowSteps.Situation now = steps.situation(instance, definition, record);
            List<String> manage = new ArrayList<>(manage(instance, now));
            manage.addAll(revisable(instance, definition, record));
            return steps.status(instance, definition, now, record, manage);
        });
    }

    // ---------------------------------------------------------------- stage

    @Override
    public Stage stage(String documentType, String name) {
        return stage(steps.readable(documentType, name));
    }

    /**
     * From the record's state field and the cached published workflow, so a hook pays no query. Only a state the
     * published version doesn't know (a record still on an older version, or a document without the state field) reads
     * the record's workflow row. A record saved before its workflow started counts as being in the first state.
     */
    @Override
    public Stage stage(BaobabDocument record) {
        String documentType = record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName();
        BResourceDefinition type = registry.getRequired(documentType);
        boolean finalType = type.submittable();
        int docstatus = record.getDocstatus() == null ? 0 : record.getDocstatus();
        Object from = type.fieldMap().containsKey(BResourceDefinition.AMENDED_FROM) ? record.fieldValue(BResourceDefinition.AMENDED_FROM) : null;
        boolean amendment = from != null && !from.toString().isBlank();

        Optional<WorkflowCatalog.Published> published = catalog.forDocument(documentType);
        if (published.isEmpty()) return new Stage(Stage.Progress.NONE, null, finalType, docstatus, amendment);
        WorkflowDefinition definition = published.get().definition();
        Object written = type.fieldMap().containsKey(definition.stateField()) ? record.fieldValue(definition.stateField()) : null;
        Optional<WorkflowDefinition.State> state = written == null ? Optional.empty() : definition.state(written.toString());
        if (state.isEmpty() && record.getId() != null) {
            state = store.instance(documentType, record.getId().toString())
                    .flatMap(instance -> catalog.version(instance.getWorkflow()).state(instance.getState()));
        }
        WorkflowDefinition.State now = state.orElse(definition.first());
        return new Stage(progress(now), now.name(), finalType, docstatus, amendment);
    }

    private static Stage.Progress progress(WorkflowDefinition.State state) {
        return switch (state.kind()) {
            case DRAFT -> Stage.Progress.DRAFT;
            case REVIEW -> Stage.Progress.IN_REVIEW;
            case CORRECTIONS -> Stage.Progress.RETURNED;
            case FINAL -> switch (state.outcome()) {
                case "approved" -> Stage.Progress.APPROVED;
                case "rejected" -> Stage.Progress.REJECTED;
                default -> Stage.Progress.DONE;
            };
        };
    }

    /**
     * The record's workflow, starting it now when a published workflow applies but the record has none yet: one saved
     * while its workflow was off joins it once the workflow is on again, without being saved again.
     */
    private Optional<WorkflowInstance> joined(String documentType, BaobabDocument record) {
        Optional<WorkflowInstance> found = store.instance(documentType, record.getId().toString());
        if (found.isPresent() || catalog.forDocument(documentType).isEmpty()) return found;
        start(documentType, record);
        return store.instance(documentType, record.getId().toString());
    }

    // ---------------------------------------------------------------- act

    @Override
    public Result act(String documentType, String name, String action, Act act) {
        return Objects.requireNonNull(transaction.execute(status -> decide(documentType, name, action, act)));
    }

    @Override
    public List<Result> actMany(String documentType, Map<String, String> expectedSteps, String action, Act act) {
        if (expectedSteps.size() > MAX_BULK)
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED, "Choose at most " + MAX_BULK + " records at a time.");
        if (MANAGE.contains(action) || REVISE.equals(action))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED, action + " is done one request at a time.");
        List<Result> results = new ArrayList<>();
        for (Map.Entry<String, String> entry : expectedSteps.entrySet()) {
            String name = entry.getKey();
            try {
                String key = act.key() == null ? null : act.key() + ":" + name;
                Act each = new Act(act.reason(), entry.getValue(), key);
                results.add(Objects.requireNonNull(eachOnItsOwn.execute(status -> decide(documentType, name, action, each))));
            } catch (BaobabException refused) {
                results.add(new Result(documentType, name, action, false, false, "", refused.getErrorCode(), refused.getMessage()));
            }
        }
        return results;
    }

    private static String blank(@Nullable String text) {
        return text == null ? "" : text.trim();
    }

    /**
     * A request key as stored: the caller's key joined to who sent it, hashed to a fixed length, so two people's equal
     * keys never meet and nobody's key can stand for another's decision.
     */
    static @Nullable String storedKey(@Nullable String key, String actor) {
        if (key == null || key.isBlank()) return null;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((actor + "\n" + key.trim()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private Result decide(String documentType, String name, String action, Act raw) {
        String actor = steps.me().map(WorkflowSteps.Me::email).orElse("system");
        Act act = new Act(raw.reason(), raw.expectedStep(), storedKey(raw.key(), actor), raw.to(), raw.group());
        BaobabDocument record = steps.readable(documentType, name);
        WorkflowInstance found = joined(documentType, record)
                .orElseThrow(() -> new BaobabWorkflowException(BaobabWorkflowException.Reason.NO_WORKFLOW, name + " has no workflow."));
        store.lock(found);
        // A request key is looked up under the record's lock, so a repeat sent at the same time waits for the first, and
        // only among this person's own decisions, so one caller's key never stands for another's vote.
        if (act.key() != null && !act.key().isBlank()) {
            Optional<WorkflowAction> done = store.byKey(act.key());
            if (done.isPresent()) {
                WorkflowAction first = done.get();
                // The same key for another request is a mistake in the caller, not a repeat: refuse it rather than report success.
                if (!first.getReferenceType().equals(documentType) || !Objects.equals(first.getReferenceName(), name) || !first.getAction().equals(action))
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED,
                            "This request key was already used for " + first.getAction() + " on " + first.getReferenceName() + ". Use a new key.");
                // A repeat must be the same request: same step seen and same reason.
                Object seen = first.fieldValue(WorkflowAction.STEP);
                if (act.expectedStep() != null && !act.expectedStep().equals(seen == null ? null : seen.toString())
                        || !Objects.equals(blank(first.getReason()), blank(act.reason())))
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED,
                            "This request key was already used with a different step or reason. Use a new key.");
                // The result of the first request, not the record's state now.
                String state = first.getNextState() != null ? first.getNextState() : first.getCurrentState();
                return new Result(first.getReferenceType(), first.getReferenceName(), first.getAction(), true, first.getNextState() != null, state,
                        null, "Already done.");
            }
        }
        WorkflowInstance instance = store.reload(found);
        if (REVISE.equals(action)) return revise(instance, record, act);
        if (WorkflowInstance.DONE.equals(instance.getStatus()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.STALE, name + " is already " + instance.getState() + ".");
        if (act.expectedStep() != null && !act.expectedStep().equals(instance.getCurrentStep()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.STALE, "This request moved on since you opened it. Reload to continue.");
        WorkflowDefinition definition = catalog.version(instance.getWorkflow());
        WorkflowDefinition.State state = definition.requireState(instance.getState());
        if (MANAGE.contains(action)) return manage(instance, definition, state, record, action, act);
        List<WorkflowDefinition.Transition> moves = definition.moves(state.name(), action);
        if (moves.isEmpty())
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.UNKNOWN_ACTION, "\"" + action + "\" is not an action at " + state.name() + ".");

        // Versions published before this was refused: a maker's own step never ends the request as approved.
        if (moves.stream().anyMatch(move -> definition.approvesWithoutReview(move, state.name())))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, "\"" + action + "\" would approve this request without a reviewer, so it is refused. Ask whoever runs your workflows to send it to a review step.");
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
        String target = moveTo(instance, definition, state, move, decision, record, reason);
        taken.setNextState(target);
        store.save(taken);
        return new Result(documentType, record.getName(), action, true, true, target, null, "Moved to " + target + ".");
    }

    /** Applies a move: closes the step, opens the next one (or finishes), and writes the state on the record. */
    private String moveTo(WorkflowInstance instance, WorkflowDefinition definition, WorkflowDefinition.State from,
            WorkflowDefinition.Transition move, WorkflowDefinition.Decision decision, BaobabDocument record, String reason) {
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
        metadata.put("workflow_outcome", definition.requireState(target).outcome());
        hooks.fire(instance.getReferenceType(), HookEvent.WORKFLOW_TRANSITION, record, HookContext.fromTenantContext(record, null, HookEvent.WORKFLOW_TRANSITION, metadata));

        WorkflowDefinition.State next = definition.requireState(target);
        steps.close(instance.getCurrentStep(), decision.name().toLowerCase());
        instance.setState(next.name());
        instance.setStateKind(kind(next));
        String actor = steps.me().map(WorkflowSteps.Me::email).orElse("system");
        String why = reason == null ? "" : reason;
        if (next.isFinal()) {
            instance.setStatus(WorkflowInstance.DONE);
            instance.setOutcome(next.outcome());
            instance.setFinishedAt(Instant.now());
            instance.setCurrentStep(null);
            List<String> told = new ArrayList<>(List.of(instance.getMaker() == null ? "" : instance.getMaker()));
            if (definition.notices().finishToDeciders()) told.addAll(deciders(instance, record, actor));
            notices.send("rejected".equals(next.outcome()) ? SystemEvents.WORKFLOW_REJECTED : SystemEvents.WORKFLOW_APPROVED,
                    instance.getReferenceType(), record, List.of(), told, next.name(), Map.of("by", actor, "reason", why));
        } else {
            WorkflowStep step = steps.open(instance, definition, next, record);
            instance.setCurrentStep(step.getName());
            if (definition.visibility() == WorkflowDefinition.Visibility.PARTICIPANTS || !next.editable().isEmpty())
                shareWithStep(instance.getReferenceType(), record, step, !next.editable().isEmpty());
            if (next.kind() == WorkflowDefinition.Kind.REVIEW) waiting(instance, record, step, SystemEvents.WORKFLOW_WAITING, Map.of());
            else if (decision == WorkflowDefinition.Decision.RETURN && next.makerState())
                notices.send(SystemEvents.WORKFLOW_RETURNED, instance.getReferenceType(), record, List.of(),
                        List.of(instance.getMaker() == null ? "" : instance.getMaker()), next.name(), Map.of("by", actor, "reason", why));
        }
        store.save(instance);
        writeState(instance.getReferenceType(), record, definition, next.name());
        if (next.submits()) submitFinal(instance.getReferenceType(), record);
        fireMoved(instance.getReferenceType(), record, metadata);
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
                            failed(failure, "The condition \"" + move.whenRule() + "\" failed, so nothing moved."), List.of(), failure);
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
    private BaobabFinalDocuments finalDocuments;

    @Autowired(required = false)
    void finalDocuments(BaobabFinalDocuments finalDocuments) {
        this.finalDocuments = finalDocuments;
    }

    /**
     * The approval that ends the request submits a final document, in the same transaction, so a refusal from a submit
     * hook undoes the approval too. The workflow is the authority here, so the approver needs no submit action of their own.
     */
    /**
     * Tells transition hooks about the move with the record as it is now (its new state, and submitted when the move
     * submits it) and the record before the move as the old one, so {@code Baobab.stage(record)} and
     * {@code context.became(Stage::isApproved)} answer for the new state.
     */
    private void fireMoved(String documentType, BaobabDocument before, Map<String, Object> metadata) {
        BaobabDocument now = documents.getDocument(documentType, before.getName()).orElse(before);
        hooks.fire(documentType, HookEvent.WORKFLOW_TRANSITIONED, now, HookContext.fromTenantContext(now, before, HookEvent.WORKFLOW_TRANSITIONED, metadata));
    }

    private void submitFinal(String documentType, BaobabDocument record) {
        if (finalDocuments == null || !registry.getRequired(documentType).submittable()) return;
        BaobabDocument fresh = documents.getDocument(documentType, record.getName()).orElse(record);
        if (!fresh.isDraft()) return;
        finalDocuments.submitTrusted(documentType, record.getName());
    }

    private void writeState(String documentType, BaobabDocument record, WorkflowDefinition definition, String state) {
        if (!registry.getRequired(documentType).fieldMap().containsKey(definition.stateField())) return;
        BaobabDocument fresh = documents.getDocument(documentType, record.getName()).orElse(record);
        documents.applyInput(documentType, fresh, Map.of(definition.stateField(), state));
        String before = WRITING.get();
        WRITING.set(writingKey(documentType, fresh.getId()));
        try {
            TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()), () -> documents.save(fresh));
        } finally {
            if (before == null) WRITING.remove();
            else WRITING.set(before);
        }
    }

    // ---------------------------------------------------------------- revise

    /** Revise, on an approved request whose workflow allows it, for people who may change the record. */
    private List<String> revisable(WorkflowInstance instance, WorkflowDefinition definition, BaobabDocument record) {
        if (!definition.revisable() || !WorkflowInstance.DONE.equals(instance.getStatus())) return List.of();
        WorkflowDefinition.State state = definition.states().stream().filter(each -> each.name().equals(instance.getState())).findFirst().orElse(null);
        if (state == null || !"approved".equals(state.outcome())) return List.of();
        if (steps.me().isPresent() && !access.allows(instance.getReferenceType(), BaobabRecordAccess.WRITE, record)) return List.of();
        return List.of(REVISE);
    }

    /** Starts a new round from the first step; the approval before it stays in the journey. */
    private Result revise(WorkflowInstance instance, BaobabDocument record, Act act) {
        WorkflowDefinition definition = catalog.version(instance.getWorkflow());
        if (revisable(instance, definition, record).isEmpty())
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, !definition.revisable()
                    ? "This workflow does not allow revising an approved request."
                    : "Only an approved request can be revised, by someone who may change it.");
        String reason = act.reason() == null ? null : act.reason().trim();
        if (reason != null && reason.length() > MAX_REASON) reason = reason.substring(0, MAX_REASON);
        String from = instance.getState();
        WorkflowDefinition.State first = definition.first();
        steps.note(instance, record, REVISE, "revise", reason == null || reason.isEmpty() ? null : reason);
        instance.setStatus(WorkflowInstance.ACTIVE);
        instance.setOutcome(null);
        instance.setFinishedAt(null);
        instance.setState(first.name());
        instance.setStateKind(kind(first));
        instance.setRevision(instance.getRevision() + 1);
        instance.setRound(1);
        steps.me().ifPresent(me -> instance.setMaker(me.email()));
        WorkflowStep step = steps.open(instance, definition, first, record);
        instance.setCurrentStep(step.getName());
        store.save(instance);
        writeState(instance.getReferenceType(), record, definition, first.name());
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("document_type", instance.getReferenceType());
        metadata.put("workflow", definition.name());
        metadata.put("workflow_from", from);
        metadata.put("workflow_to", first.name());
        metadata.put("workflow_action", REVISE);
        metadata.put("workflow_decision", "revise");
        metadata.put("workflow_outcome", "");
        fireMoved(instance.getReferenceType(), record, metadata);
        return new Result(instance.getReferenceType(), record.getName(), REVISE, true, true, first.name(), null,
                "Back at " + first.name() + " for a new approval.");
    }

    // ---------------------------------------------------------------- manage: hold, release, reassign

    private static final Set<String> MANAGE = Set.of(HOLD, RELEASE, REASSIGN);

    /** Hold, Release and Reassign, when the current user manages this document's workflows and the step is a review. */
    private List<String> manage(WorkflowInstance instance, WorkflowSteps.Situation now) {
        WorkflowStep step = now.step();
        if (step == null || now.state().kind() != WorkflowDefinition.Kind.REVIEW || !WorkflowInstance.ACTIVE.equals(instance.getStatus())) return List.of();
        if (steps.me().isPresent() && !security.hasDocumentPermission(instance.getReferenceType(), WorkflowSetup.ACTION))
            return step.getHeldSince() == null && supervises(now) ? List.of(REASSIGN) : List.of();
        return step.getHeldSince() != null ? List.of(RELEASE) : List.of(HOLD, REASSIGN);
    }

    static final int REASSIGN_CHOICES = 20;

    @Override
    public List<Person> reassignChoices(String documentType, String name, String query) {
        BaobabDocument record = steps.readable(documentType, name);
        WorkflowInstance instance = joined(documentType, record).orElse(null);
        if (instance == null) return List.of();
        WorkflowSteps.Situation now = steps.situation(instance, catalog.version(instance.getWorkflow()), record);
        if (!manage(instance, now).contains(REASSIGN)) return List.of();
        Set<String> excluded = new HashSet<>(now.excluded());
        if (instance.getMaker() != null) excluded.add(WorkflowPeople.normal(instance.getMaker()));
        boolean manager = steps.me().isEmpty() || security.hasDocumentPermission(instance.getReferenceType(), WorkflowSetup.ACTION);
        List<String> team = manager ? null : people.team(steps.me().get().email());
        return people.choices(query, team, excluded, REASSIGN_CHOICES);
    }

    /** Whether the current user is the superior of someone still to decide, at a state that lets superiors reassign. */
    private boolean supervises(WorkflowSteps.Situation now) {
        if (now.state().reassignBy() != WorkflowDefinition.ReassignBy.SUPERIORS || steps.me().isEmpty()) return false;
        String me = steps.me().get().email();
        return waitingPeople(now.step()).stream().anyMatch(person -> people.superiorOf(person).map(me::equals).orElse(false));
    }

    /** The named people still to decide a step, at most {@value #MAX_SUPERIOR_LOOKUPS}; a role too large to remember gives none. */
    private List<String> waitingPeople(WorkflowStep step) {
        return steps.waitingKeys(step).stream().filter(key -> key.startsWith("user:")).map(key -> key.substring(5))
                .limit(MAX_SUPERIOR_LOOKUPS).toList();
    }

    private static final int MAX_SUPERIOR_LOOKUPS = 20;

    /** Everyone who decided a step since this run of the workflow started (approved, rejected, returned or moved it), except {@code actor}. */
    private List<String> deciders(WorkflowInstance instance, BaobabDocument record, String actor) {
        Set<String> found = new LinkedHashSet<>();
        for (WorkflowAction action : store.history(instance.getReferenceType(), String.valueOf(record.getId())))
            if ((instance.getStartedAt() == null || action.getActedAt() == null || !action.getActedAt().isBefore(instance.getStartedAt()))
                    && WorkflowSteps.VOTES.contains(action.getDecision()) && action.getCompletedBy() != null)
                found.add(action.getCompletedBy());
        found.remove(actor);
        return List.copyOf(found);
    }

    private Result manage(WorkflowInstance instance, WorkflowDefinition definition, WorkflowDefinition.State state, BaobabDocument record,
            String action, Act act) {
        WorkflowStep step = store.step(instance.getCurrentStep()).orElse(null);
        WorkflowSteps.Situation now = steps.situation(instance, definition, record);
        if (!manage(instance, now).contains(action))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, step != null && step.getHeldSince() == null && RELEASE.equals(action)
                    ? "This step is not on hold." : "Only people who manage " + instance.getReferenceType() + " workflows can " + action.toLowerCase() + " a review step.");
        String reason = act.reason() == null ? "" : act.reason().trim();
        if (reason.length() > MAX_REASON) reason = reason.substring(0, MAX_REASON);
        if (!RELEASE.equals(action) && reason.isEmpty())
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.REASON_REQUIRED, "Give a reason to " + action.toLowerCase() + ".");
        Instant moment = Instant.now();
        switch (action) {
            case HOLD -> {
                step.setHeldSince(moment);
                step.setHeldReason(reason);
                store.save(step);
                steps.note(instance, record, action, "hold", reason);
                notices.send(SystemEvents.WORKFLOW_HELD, instance.getReferenceType(), record, steps.waitingKeys(step),
                        List.of(instance.getMaker() == null ? "" : instance.getMaker()), state.name(), Map.of("what", "was put on hold", "reason", reason));
                return new Result(instance.getReferenceType(), record.getName(), action, true, false, state.name(), null, "On hold.");
            }
            case RELEASE -> {
                Duration held = Duration.between(step.getHeldSince(), moment);
                if (step.getDueAt() != null) step.setDueAt(step.getDueAt().plus(held));
                if (step.getRemindAt() != null && step.getRemindedAt() == null) step.setRemindAt(step.getRemindAt().plus(held));
                step.setHeldSince(null);
                step.setHeldReason(null);
                store.save(step);
                store.moveDue(step.getName(), step.getDueAt());
                steps.note(instance, record, action, "release", reason.isEmpty() ? null : reason);
                notices.send(SystemEvents.WORKFLOW_HELD, instance.getReferenceType(), record, steps.waitingKeys(step),
                        List.of(instance.getMaker() == null ? "" : instance.getMaker()), state.name(),
                        Map.of("what", "was released", "reason", reason.isEmpty() ? "it can be decided again" : reason));
                return new Result(instance.getReferenceType(), record.getName(), action, true, false, state.name(), null, "Released.");
            }
            default -> {
                String to = act.to() == null ? "" : act.to().trim();
                if (!to.isEmpty() && !to.contains("@"))  // a user picked in Desk arrives by id
                    to = documents.getDocument(BaobabConstants.Resources.USER, to).map(user -> user.fieldValue("email"))
                            .map(Object::toString).orElse("");
                to = WorkflowPeople.normal(to);
                if (to.isEmpty() || !to.contains("@"))
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED, "Name the person to reassign it to, by email.");
                if (!people.active(to))
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, to + " is not an active user here, so cannot decide it. Choose someone else.");
                if (to.equals(instance.getMaker()) || now.excluded().contains(to))
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, to + " submitted this request or approved another level, so cannot decide it.");
                boolean manager = steps.me().isEmpty() || security.hasDocumentPermission(instance.getReferenceType(), WorkflowSetup.ACTION);
                String me = steps.me().map(WorkflowSteps.Me::email).orElse("system");
                if (!manager && !people.inTeam(me, to))
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.NOT_ELIGIBLE, to + " is not in your team, so you cannot give them this. Choose someone in your team, or ask someone who manages this workflow.");
                List<String> before = steps.waitingKeys(step);
                List<Gate.Leaf> groups = state.approvers().leaves();
                Integer group = act.group();
                if (group == null && groups.size() == 1) group = 0;
                if (group == null || group < 0 || group >= groups.size())
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED, "Say which group " + to + " counts toward: "
                            + String.join(", ", groups.stream().map(Gate.Leaf::describe).toList()) + ".");
                List<String> added = steps.addSeat(step, to, group, record, "Reassigned: " + reason, instance.getMaker());
                steps.note(instance, record, action, "reassign", to + ": " + reason);
                share(record, "user:" + to, !state.editable().isEmpty());
                notices.send(SystemEvents.WORKFLOW_ESCALATED, instance.getReferenceType(), record, added.isEmpty() ? List.of("user:" + to) : added,
                        List.of(), state.name(), Map.of("reason", reason));
                String chosen = "user:" + to;
                List<String> earlier = before.stream().filter(key -> !key.equals(chosen)).toList();
                if (!earlier.isEmpty())
                    notices.send(SystemEvents.WORKFLOW_REASSIGNED, instance.getReferenceType(), record, earlier, List.of(), state.name(),
                            Map.of("by", names.userName(me), "to", names.userName(to), "reason", reason));
                return new Result(instance.getReferenceType(), record.getName(), action, true, false, state.name(), null, "Reassigned to " + to + ".");
            }
        }
    }

    // ---------------------------------------------------------------- timers

    /** Sends a step's reminder, once. Called by {@link WorkflowTimers} after it claimed the reminder. */
    void remind(String stepName) {
        transaction.executeWithoutResult(status -> current(stepName).ifPresent(at -> {
            WorkflowStep step = at.step();
            waiting(at.instance(), at.record(), step, SystemEvents.WORKFLOW_REMINDER, Map.of());
            steps.note(at.instance(), at.record(), "Reminder", "remind", "Due " + WorkflowNotices.when(step.getDueAt()));
        }));
    }

    /**
     * Handles a step past its due time, once: tells the people still waiting and anyone on_overdue names, escalates,
     * and takes the timed move. Called by {@link WorkflowTimers} after it claimed the step.
     */
    void overdue(String stepName) {
        transaction.executeWithoutResult(status -> current(stepName).ifPresent(at -> {
            WorkflowInstance instance = at.instance();
            WorkflowStep step = at.step();
            BaobabDocument record = at.record();
            WorkflowDefinition definition = catalog.version(instance.getWorkflow());
            WorkflowDefinition.State state = definition.requireState(instance.getState());
            WorkflowDefinition.Overdue rules = state.overdue();
            List<String> extra = new ArrayList<>();
            if (rules != null) for (Gate.Leaf leaf : rules.tell()) extra.addAll(steps.keysFor(leaf, record, instance.getMaker()));
            Map<String, Object> data = Map.of("since", WorkflowNotices.when(step.getEnteredAt()));
            List<String> keys = new ArrayList<>(steps.waitingKeys(step));
            keys.addAll(extra);
            notices.send(SystemEvents.WORKFLOW_OVERDUE, instance.getReferenceType(), record, keys, delegatesOf(instance, record, step), state.name(), data);
            steps.note(instance, record, "Overdue", "overdue", "No decision by " + WorkflowNotices.when(step.getDueAt()));
            if (rules != null && rules.tellSuperiors()) tellSuperiors(instance, record, step, state);
            if (rules != null && rules.escalateTo() != null) {
                List<String> added = steps.addAlternative(step, rules.escalateTo(), record, "Escalated after the due time", instance.getMaker());
                for (String key : added) share(record, key, !state.editable().isEmpty());
                steps.note(instance, record, "Escalate", "escalate", "Passed to " + names.describe(rules.escalateTo(), instance.getReferenceType()));
                notices.send(SystemEvents.WORKFLOW_ESCALATED, instance.getReferenceType(), record, added, List.of(), state.name(),
                        Map.of("reason", "it was not decided by " + WorkflowNotices.when(step.getDueAt())));
            }
            if (rules != null && rules.action() != null) {
                List<WorkflowDefinition.Transition> moves = definition.moves(state.name(), rules.action());
                WorkflowDefinition.Decision decision = definition.decision(state.name(), rules.action());
                if (moves.isEmpty() || decision == WorkflowDefinition.Decision.APPROVE) return;
                String why = "No decision within " + formatted(state.due());
                WorkflowAction taken = steps.note(instance, record, rules.action(), decision.name().toLowerCase(), why);
                String target = moveTo(instance, definition, state, pick(moves, record), decision, record, why);
                taken.setNextState(target);
                store.save(taken);
            }
        }));
    }

    /**
     * Tells the superior of each person who missed the due time, one notice per superior naming their late people, and
     * notes who was late on the journey for SLA reports. The step stays with them.
     */
    private void tellSuperiors(WorkflowInstance instance, BaobabDocument record, WorkflowStep step, WorkflowDefinition.State state) {
        Map<String, List<String>> lateBySuperior = new LinkedHashMap<>();
        List<String> late = waitingPeople(step);
        for (String person : late)
            people.superiorOf(person).ifPresent(superior -> lateBySuperior.computeIfAbsent(superior, key -> new ArrayList<>()).add(person));
        if (late.isEmpty()) return;
        steps.note(instance, record, "Late", "late", "Late: " + String.join(", ", late.stream().map(names::userName).toList()));
        lateBySuperior.forEach((superior, team) -> notices.send(SystemEvents.WORKFLOW_LATE, instance.getReferenceType(), record,
                List.of("user:" + superior), List.of(), state.name(),
                Map.of("late", String.join(", ", team.stream().map(names::userName).toList()), "due", WorkflowNotices.when(step.getDueAt()))));
    }

    private record Current(WorkflowInstance instance, WorkflowStep step, BaobabDocument record) {}

    /** The open, unheld step's instance (locked) and record, when the step is still the instance's current one. */
    private Optional<Current> current(String stepName) {
        Optional<WorkflowStep> found = store.step(stepName);
        if (found.isEmpty() || !WorkflowStep.OPEN.equals(found.get().getStatus())) return Optional.empty();
        Optional<WorkflowInstance> owner = store.instances(List.of(found.get().getInstance())).stream().findFirst();
        if (owner.isEmpty()) return Optional.empty();
        store.lock(owner.get());
        WorkflowInstance instance = store.reload(owner.get());
        WorkflowStep step = store.step(stepName).orElseThrow();
        if (!stepName.equals(instance.getCurrentStep()) || !WorkflowStep.OPEN.equals(step.getStatus()) || step.getHeldSince() != null) return Optional.empty();
        return documents.getDocument(instance.getReferenceType(), instance.getReferenceName()).map(record -> new Current(instance, step, record));
    }

    /** Tells the people still to decide a step, and their delegates, who also get to open the record. */
    private void waiting(WorkflowInstance instance, BaobabDocument record, WorkflowStep step, String event, Map<String, Object> data) {
        Map<String, Object> all = new LinkedHashMap<>(data);
        all.put("due_text", WorkflowNotices.dueText(step.getDueAt()));
        notices.send(event, instance.getReferenceType(), record, steps.waitingKeys(step), delegatesOf(instance, record, step), step.getState(), all);
    }

    /** Delegates of the people in a step's pools; each may open the record until their delegation ends. */
    private List<String> delegatesOf(WorkflowInstance instance, BaobabDocument record, WorkflowStep step) {
        List<String> emails = new ArrayList<>();
        for (WorkflowDelegations.Active delegation : delegations.matching(steps.poolKeys(step.getName()), instance.getReferenceType())) {
            if (delegation.delegate().equals(instance.getMaker())) continue;
            delegations.share(delegation, record);
            emails.add(delegation.delegate());
        }
        return emails;
    }

    private static String formatted(Duration due) {
        if (due == null) return "the due time";
        if (due.toDays() > 0 && due.toHours() % 24 == 0) return due.toDays() + "d";
        if (due.toHours() > 0 && due.toMinutes() % 60 == 0) return due.toHours() + "h";
        return due.toMinutes() + "m";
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
    public BaobabWorkflows.Count pendingCount() {
        return queries.pendingCount();
    }

    @Override
    public List<Request> requests(Requests query) {
        return queries.requests(query);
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

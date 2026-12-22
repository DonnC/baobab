package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.WorkflowAction;
import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.document.WorkflowStep;
import com.baobab.core.document.WorkflowStepPool;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.security.BaobabCurrentUser;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.workflow.BaobabWorkflows;
import com.baobab.core.workflow.Gate;
import com.baobab.core.workflow.GateEvaluator;
import com.baobab.core.workflow.WorkflowDefinition;
import com.baobab.core.workflow.WorkflowDefinition.Decision;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Opening, closing and reading steps: who may act on the current step, what they still need, and the decision
 * records. Shared by the engine (to act) and the reads (to show).
 */
@Component
class WorkflowSteps {
    /** The person acting: their email and role names. Empty for trusted app code running as the system. */
    record Me(String email, List<String> roles) {}

    /** Everything about the current step that decides who may act and whether it can move. */
    record Situation(WorkflowDefinition.State state, WorkflowStep step, List<WorkflowAction> decisions, List<Set<String>> remembered,
            Set<String> excluded, GateEvaluator.Result evaluation, String myPart, List<String> actions, String why) {}

    private final WorkflowStore store;
    private final WorkflowPeople people;
    private final GenericDocumentService documents;
    private final BaobabRecordAccess access;
    private final BaobabSecurityService security;
    private final ObjectMapper mapper;

    WorkflowSteps(WorkflowStore store, WorkflowPeople people, GenericDocumentService documents, BaobabRecordAccess access,
            BaobabSecurityService security, ObjectMapper mapper) {
        this.store = store;
        this.people = people;
        this.documents = documents;
        this.access = access;
        this.security = security;
        this.mapper = mapper;
    }

    Optional<Me> me() {
        if (TenantContext.current().map(TenantExecution::systemMode).orElse(true)) return Optional.empty();
        BaobabSecuritySnapshot snapshot = security.currentSnapshot();
        BaobabCurrentUser user = snapshot == null ? null : snapshot.currentUser();
        if (user == null || user.email() == null) return Optional.empty();
        return Optional.of(new Me(WorkflowPeople.normal(user.email()), user.roles() == null ? List.of() : user.roles()));
    }

    /** The record, if the current person may read it; otherwise "not found", so its existence is not given away. */
    BaobabDocument readable(String documentType, String name) {
        BaobabDocument record = documents.getDocument(documentType, name).orElseThrow(() -> new BaobabNotFoundException(documentType, name));
        if (me().isPresent() && !access.allows(documentType, BaobabRecordAccess.READ, record)) throw new BaobabNotFoundException(documentType, name);
        return record;
    }

    Situation situation(WorkflowInstance instance, WorkflowDefinition definition, BaobabDocument record) {
        WorkflowStep step = store.step(instance.getCurrentStep()).orElse(null);
        return situation(instance, definition, record, step, step == null ? List.of() : store.decisions(step.getName()), me());
    }

    /** The same, with the step and its decisions already read, as My approvals reads them for a whole page at once. */
    Situation situation(WorkflowInstance instance, WorkflowDefinition definition, BaobabDocument record, WorkflowStep step,
            List<WorkflowAction> decisions, Optional<Me> me) {
        WorkflowDefinition.State state = definition.requireState(instance.getState());
        if (state.isFinal() || WorkflowInstance.DONE.equals(instance.getStatus()))
            return new Situation(state, step, decisions, List.of(), Set.of(), null, "viewer", List.of(), null);

        if (state.makerState()) {
            boolean maker = me.isPresent() && me.get().email().equals(instance.getMaker());
            boolean editor = me.isEmpty() || access.allows(instance.getReferenceType(), BaobabRecordAccess.WRITE, record);
            boolean allowed = "maker".equals(state.editableBy()) ? maker || me.isEmpty() : editor;
            List<String> actions = allowed ? definition.actions(state.name()).stream()
                    .filter(action -> definition.moves(state.name(), action).getFirst().by() == null || maker || me.isEmpty()).toList() : List.of();
            String why = actions.isEmpty() ? "Waiting for " + (instance.getMaker() == null ? "the maker" : instance.getMaker()) + " to "
                    + (state.kind() == WorkflowDefinition.Kind.CORRECTIONS ? "make the changes and resubmit." : "submit it.") : null;
            return new Situation(state, step, decisions, List.of(), Set.of(), null, maker ? "maker" : "viewer", actions, why);
        }

        Snapshot snapshot = snapshot(step);
        Gate gate = state.approvers();
        GateEvaluator.People view = people.view(gate, record, snapshot.leaves(), snapshot.excluded());
        List<String> approvers = new ArrayList<>();
        List<String> rejecters = new ArrayList<>();
        for (WorkflowAction decision : decisions) {
            if ("approve".equals(decision.getDecision())) approvers.add(decision.getCompletedBy());
            if ("reject".equals(decision.getDecision())) rejecters.add(decision.getCompletedBy());
        }
        GateEvaluator.Result evaluation = GateEvaluator.evaluate(gate, view, approvers, rejecters);
        if (me.isEmpty())
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "approver", definition.actions(state.name()), null);
        String email = me.get().email();
        boolean decided = decisions.stream().anyMatch(d -> email.equals(d.getCompletedBy()));
        boolean eligible = gate.leaves().stream().anyMatch(leaf -> view.member(leaf, email));
        if (decided)
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "decided", List.of(), "You already decided on this step.");
        if (eligible)
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "approver", definition.actions(state.name()), null);
        boolean maker = email.equals(instance.getMaker());
        String why = maker ? "You submitted this request, so someone else approves it." : "Waiting for " + waitingFor(evaluation) + ".";
        return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, maker ? "maker" : "viewer", List.of(), why);
    }

    BaobabWorkflows.Status status(WorkflowInstance instance, WorkflowDefinition definition, Situation now, BaobabDocument record) {
        List<BaobabWorkflows.Needed> needed = new ArrayList<>();
        if (now.evaluation() != null)
            for (GateEvaluator.LeafStatus leaf : now.evaluation().leaves()) needed.add(new BaobabWorkflows.Needed(leaf.leaf().describe(), leaf.need(), leaf.approved()));
        List<BaobabWorkflows.Action> actions = now.actions().stream().map(action -> {
            WorkflowDefinition.Transition first = definition.moves(now.state().name(), action).getFirst();
            return new BaobabWorkflows.Action(action, definition.decision(now.state().name(), action).name().toLowerCase(), first.reason(), first.help());
        }).toList();
        BaobabWorkflows.Returned returned = null;
        if (now.state().makerState() && instance.getRound() > 1) {
            List<WorkflowAction> history = store.history(instance.getReferenceType(), instance.getReferenceId());
            for (int i = history.size() - 1; i >= 0; i--) {
                WorkflowAction action = history.get(i);
                if ("return".equals(action.getDecision())) {
                    returned = new BaobabWorkflows.Returned(action.getCompletedBy(), action.getReason() == null ? "" : action.getReason(), action.getCurrentState());
                    break;
                }
            }
        }
        WorkflowStep step = now.step();
        return new BaobabWorkflows.Status(definition.name(), instance.getWorkflowVersion(), instance.getState(), instance.getStateKind(),
                instance.getRound(), instance.getRevision(), instance.getCurrentStep(), step == null ? null : step.getEnteredAt(),
                step == null ? null : step.getDueAt(), instance.getStatus(), instance.getOutcome(), now.state().help(), needed,
                now.myPart(), now.why(), actions, returned);
    }

    /** Opens a step for a state: remembers the approvers, files it for My approvals, and refuses a step nobody can approve. */
    WorkflowStep open(WorkflowInstance instance, WorkflowDefinition definition, WorkflowDefinition.State state, BaobabDocument record) {
        WorkflowStep step = new WorkflowStep();
        step.setInstance(instance.getName());
        step.setReferenceType(instance.getReferenceType());
        step.setReferenceName(instance.getReferenceName());
        step.setState(state.name());
        step.setRound(instance.getRound());
        step.setRevision(instance.getRevision());
        step.setStatus(WorkflowStep.OPEN);
        Instant now = Instant.now();
        step.setEnteredAt(now);
        step.setDueAt(state.due() == null ? null : now.plus(state.due()));
        Set<String> keys = new LinkedHashSet<>();
        if (state.kind() == WorkflowDefinition.Kind.REVIEW) {
            Set<String> excluded = excluded(instance, state.name());
            List<Set<String>> remembered = new ArrayList<>();
            for (Gate.Leaf leaf : state.approvers().leaves()) {
                Set<String> pool = people.remember(leaf, record, excluded);
                remembered.add(pool);
                keys.addAll(people.keysOf(leaf, pool));
            }
            GateEvaluator.Result possible = GateEvaluator.evaluate(state.approvers(),
                    people.view(state.approvers(), record, remembered, excluded), List.of(), List.of());
            if (possible.outcome() == GateEvaluator.Outcome.FAILED)
                throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, "Nobody can approve at " + state.name() + ": "
                        + waitingFor(possible) + " has nobody who may act. Ask an administrator to assign the role.");
            step.setSnapshot(write(new Snapshot(remembered, excluded, List.copyOf(keys))));
        } else if (state.kind() == WorkflowDefinition.Kind.CORRECTIONS && instance.getMaker() != null) {
            keys.add("user:" + instance.getMaker());
            step.setSnapshot(write(new Snapshot(List.of(), Set.of(), List.copyOf(keys))));
        }
        WorkflowStep saved = store.insert(step);
        for (String key : keys) {
            WorkflowStepPool pool = new WorkflowStepPool();
            pool.setStep(saved.getName());
            pool.setInstance(instance.getName());
            pool.setReferenceType(instance.getReferenceType());
            pool.setReferenceName(instance.getReferenceName());
            pool.setState(state.name());
            pool.setPoolKey(key);
            pool.setStatus(WorkflowStep.OPEN);
            pool.setEnteredAt(now);
            pool.setDueAt(saved.getDueAt());
            store.insert(pool);
        }
        return saved;
    }

    void close(String stepName, String outcome) {
        store.step(stepName).ifPresent(step -> {
            step.setStatus(WorkflowStep.DONE);
            step.setOutcome(outcome);
            step.setClosedAt(Instant.now());
            store.save(step);
            store.closePools(step.getName());
        });
    }

    List<String> poolKeys(String stepName) {
        return store.step(stepName).map(step -> snapshot(step).keys()).orElse(List.of());
    }

    WorkflowAction record(WorkflowInstance instance, Situation now, BaobabDocument record, String action, Decision decision, String reason, String key) {
        WorkflowAction taken = new WorkflowAction();
        taken.setReferenceType(instance.getReferenceType());
        taken.setReferenceId(instance.getReferenceId());
        taken.setReferenceName(record.getName());
        taken.setStep(instance.getCurrentStep());
        taken.setRound(instance.getRound());
        taken.setRevision(instance.getRevision());
        taken.setCurrentState(instance.getState());
        taken.setAction(action);
        taken.setDecision(decision.name().toLowerCase());
        taken.setReason(reason == null || reason.isEmpty() ? null : reason);
        taken.setIdempotencyKey(key == null || key.isBlank() ? null : key.trim());
        taken.setCompletedBy(me().map(Me::email).orElse("system"));
        taken.setActedAt(Instant.now());
        return store.insert(taken);
    }

    String materialValues(WorkflowDefinition definition, BaobabDocument record) {
        Map<String, String> values = new LinkedHashMap<>();
        definition.materialFields().forEach(field -> values.put(field, record.fieldValue(field) == null ? null : record.fieldValue(field).toString()));
        return mapper.writeValueAsString(values);
    }

    boolean materialChanged(WorkflowInstance instance, WorkflowDefinition definition, BaobabDocument record) {
        if (instance.getMaterialSnapshot() == null || definition.materialFields().isEmpty()) return false;
        return !instance.getMaterialSnapshot().equals(materialValues(definition, record));
    }

    /** The maker, and anyone who approved another level of this submission. */
    private Set<String> excluded(WorkflowInstance instance, String state) {
        Set<String> excluded = new LinkedHashSet<>();
        if (instance.getMaker() != null) excluded.add(instance.getMaker());
        for (WorkflowAction action : store.history(instance.getReferenceType(), instance.getReferenceId()))
            if ("approve".equals(action.getDecision()) && instance.getRevision().equals(action.getRevision()) && !state.equals(action.getCurrentState()))
                excluded.add(action.getCompletedBy());
        return excluded;
    }

    private static String waitingFor(GateEvaluator.Result evaluation) {
        List<String> parts = new ArrayList<>();
        for (GateEvaluator.LeafStatus leaf : evaluation.leaves())
            if (leaf.approved() < leaf.need() && !leaf.failed()) parts.add(leaf.leaf().describe());
        return parts.isEmpty() ? "the approvers" : String.join(" and ", parts);
    }

    record Snapshot(List<Set<String>> leaves, Set<String> excluded, List<String> keys) {}

    private Snapshot snapshot(WorkflowStep step) {
        if (step == null || step.getSnapshot() == null || step.getSnapshot().isBlank()) return new Snapshot(List.of(), Set.of(), List.of());
        JsonNode node = mapper.readTree(step.getSnapshot());
        List<Set<String>> leaves = new ArrayList<>();
        for (JsonNode leaf : node.path("leaves")) {
            if (leaf.isNull()) leaves.add(null);
            else {
                Set<String> people = new LinkedHashSet<>();
                leaf.forEach(person -> people.add(person.asString()));
                leaves.add(people);
            }
        }
        Set<String> excluded = new LinkedHashSet<>();
        node.path("excluded").forEach(person -> excluded.add(person.asString()));
        List<String> keys = new ArrayList<>();
        node.path("keys").forEach(key -> keys.add(key.asString()));
        return new Snapshot(leaves, excluded, keys);
    }

    private String write(Snapshot snapshot) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("leaves", snapshot.leaves());
        json.put("excluded", snapshot.excluded());
        json.put("keys", snapshot.keys());
        return mapper.writeValueAsString(json);
    }
}

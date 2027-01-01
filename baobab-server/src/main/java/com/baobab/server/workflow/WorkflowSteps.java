package com.baobab.server.workflow;

import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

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
            Set<String> excluded, GateEvaluator.Result evaluation, String myPart, List<String> actions, String why, String onBehalfOf) {
        Situation(WorkflowDefinition.State state, WorkflowStep step, List<WorkflowAction> decisions, List<Set<String>> remembered,
                Set<String> excluded, GateEvaluator.Result evaluation, String myPart, List<String> actions, String why) {
            this(state, step, decisions, remembered, excluded, evaluation, myPart, actions, why, null);
        }
    }

    /** Decisions that count as a person's vote on a step; holds, reassignments and timer notes do not. */
    static final Set<String> VOTES = Set.of("approve", "reject", "return", "move");

    private final WorkflowStore store;
    private final WorkflowPeople people;
    private final GenericDocumentService documents;
    private final BaobabRecordAccess access;
    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final WorkflowDelegations delegations;
    private final WorkflowNames names;

    WorkflowSteps(WorkflowStore store, WorkflowPeople people, GenericDocumentService documents, BaobabRecordAccess access,
            BaobabSecurityService security, ObjectMapper mapper, WorkflowDelegations delegations, WorkflowNames names) {
        this.delegations = delegations;
        this.names = names;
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
                    .filter(action -> definition.moves(state.name(), action).getFirst().by() == null || maker || me.isEmpty())
                    // A button that would approve without a reviewer is never offered; the engine refuses it too.
                    .filter(action -> definition.moves(state.name(), action).stream().noneMatch(move -> definition.approvesWithoutReview(move, state.name())))
                    .toList() : List.of();
            String why = actions.isEmpty() ? "Waiting for " + (instance.getMaker() == null ? "the maker" : names.userName(instance.getMaker())) + " to "
                    + (state.kind() == WorkflowDefinition.Kind.CORRECTIONS ? "make the changes and resubmit." : "submit it.") : null;
            return new Situation(state, step, decisions, List.of(), Set.of(), null, maker ? "maker" : "viewer", actions, why);
        }

        Snapshot snapshot = snapshot(step);
        Gate gate = gate(state, snapshot);
        GateEvaluator.People view = people.view(gate, record, remembered(snapshot), snapshot.excluded(), seats(snapshot));
        List<String> approvers = new ArrayList<>();
        List<String> rejecters = new ArrayList<>();
        for (WorkflowAction decision : decisions) {
            if ("approve".equals(decision.getDecision())) approvers.add(decision.getCompletedBy());
            if ("reject".equals(decision.getDecision())) rejecters.add(decision.getCompletedBy());
        }
        GateEvaluator.Result evaluation = GateEvaluator.evaluate(gate, view, approvers, rejecters);
        if (step != null && step.getHeldSince() != null)
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "viewer", List.of(),
                    "On hold: " + (step.getHeldReason() == null ? "" : step.getHeldReason()));
        if (me.isEmpty())
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "approver", definition.actions(state.name()), null);
        String email = me.get().email();
        if (!people.active(email))
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "viewer", List.of(),
                    "Your account is disabled, so you cannot decide.");
        boolean decided = decisions.stream().anyMatch(d -> VOTES.contains(d.getDecision()) && (email.equals(d.getCompletedBy()) || email.equals(d.getActedBy())));
        boolean eligible = gate.leaves().stream().anyMatch(leaf -> view.member(leaf, email));
        if (decided)
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "decided", List.of(), "You already decided on this step.");
        if (eligible)
            return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "approver", definition.actions(state.name()), null);
        boolean maker = email.equals(instance.getMaker());
        if (!maker && !snapshot.excluded().contains(email)) {
            for (WorkflowDelegations.Active delegation : delegations.forDelegate(email, instance.getReferenceType())) {
                String other = delegation.delegator();
                boolean theyDecided = decisions.stream().anyMatch(d -> VOTES.contains(d.getDecision()) && other.equals(d.getCompletedBy()));
                if (!theyDecided && gate.leaves().stream().anyMatch(leaf -> view.member(leaf, other)))
                    return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, "delegate",
                            definition.actions(state.name()), null, other);
            }
        }
        String why = maker ? "You submitted this request, so someone else approves it."
                : snapshot.excluded().contains(email) ? "You decided an earlier step of this request, so someone else decides this one."
                : "Waiting for " + waitingFor(evaluation, instance.getReferenceType()) + ".";
        return new Situation(state, step, decisions, snapshot.leaves(), snapshot.excluded(), evaluation, maker ? "maker" : "viewer", List.of(), why);
    }

    /** The situation's explanation, or that nobody now in its groups can get it through, so people know it is stuck. */
    private String why(Situation now, BaobabDocument record) {
        if (now.step() == null || now.step().getHeldSince() != null || now.evaluation() == null
                || !nobodyCanDecide(now.state(), now.step(), record, now.decisions())) return now.why();
        return "Nobody now in its approver groups can get this through. Someone who manages this workflow can reassign it.";
    }

    BaobabWorkflows.Status status(WorkflowInstance instance, WorkflowDefinition definition, Situation now, BaobabDocument record, List<String> manage) {
        List<BaobabWorkflows.Needed> needed = new ArrayList<>();
        if (now.evaluation() != null) {
            // A person reassigned into a group is named with it, so people can see the change.
            Map<Integer, Set<String>> seated = now.step() == null ? Map.of() : seats(snapshot(now.step()));
            List<Gate.Leaf> groups = now.state().approvers() == null ? List.of() : now.state().approvers().leaves();
            for (GateEvaluator.LeafStatus leaf : now.evaluation().leaves()) {
                Set<String> extra = seated.getOrDefault(groups.indexOf(leaf.leaf()), Set.of());
                String group = names.describe(leaf.leaf(), instance.getReferenceType());
                String who = extra.isEmpty() ? group
                        : group + " (" + String.join(", ", extra.stream().map(names::userName).toList()) + (extra.size() == 1 ? " also counts)" : " also count)");
                needed.add(new BaobabWorkflows.Needed(who, leaf.need(), leaf.approved()));
            }
        }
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
                now.myPart(), why(now, record), actions, returned,
                step != null && step.getHeldSince() != null ? new BaobabWorkflows.Held(step.getHeldSince(), step.getHeldReason() == null ? "" : step.getHeldReason(), heldBy(step)) : null,
                now.onBehalfOf(), manage);
    }

    private String heldBy(WorkflowStep step) {
        List<WorkflowAction> decisions = store.decisions(step.getName());
        for (int i = decisions.size() - 1; i >= 0; i--)
            if ("hold".equals(decisions.get(i).getDecision())) return decisions.get(i).getCompletedBy();
        return "";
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
        step.setRemindAt(step.getDueAt() == null || state.remindBefore() == null ? null : step.getDueAt().minus(state.remindBefore()));
        Set<String> keys = new LinkedHashSet<>();
        if (state.kind() == WorkflowDefinition.Kind.REVIEW) {
            Set<String> excluded = excluded(instance, state.name());
            List<Set<String>> remembered = new ArrayList<>();
            for (Gate.Leaf leaf : state.approvers().leaves()) {
                Set<String> pool = people.remember(leaf, record, excluded, instance.getMaker());
                remembered.add(pool);
                keys.addAll(people.keysOf(leaf, pool));
            }
            GateEvaluator.Result possible = GateEvaluator.evaluate(state.approvers(),
                    people.view(state.approvers(), record, remembered, excluded), List.of(), List.of());
            if (possible.outcome() == GateEvaluator.Outcome.FAILED)
                throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP, "Nobody can approve at " + state.name() + ": "
                        + waitingFor(possible, instance.getReferenceType()) + " has nobody who may act. Ask an administrator to assign the role.");
            step.setSnapshot(write(new Snapshot(remembered, excluded, List.copyOf(keys), List.of())));
        } else if (state.kind() == WorkflowDefinition.Kind.CORRECTIONS && instance.getMaker() != null) {
            keys.add("user:" + instance.getMaker());
            step.setSnapshot(write(new Snapshot(List.of(), Set.of(), List.copyOf(keys), List.of())));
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
        String actor = me().map(Me::email).orElse("system");
        if (now != null && now.onBehalfOf() != null) {
            taken.setCompletedBy(now.onBehalfOf());
            taken.setActedBy(actor);
        } else {
            taken.setCompletedBy(actor);
        }
        taken.setActedAt(Instant.now());
        return store.insert(taken);
    }

    /** A note on a step that is not a vote: a hold, release, reassignment, reminder, escalation or timer move. */
    WorkflowAction note(WorkflowInstance instance, BaobabDocument record, String action, String decision, String reason) {
        WorkflowAction taken = new WorkflowAction();
        taken.setReferenceType(instance.getReferenceType());
        taken.setReferenceId(instance.getReferenceId());
        taken.setReferenceName(record.getName());
        taken.setStep(instance.getCurrentStep());
        taken.setRound(instance.getRound());
        taken.setRevision(instance.getRevision());
        taken.setCurrentState(instance.getState());
        taken.setAction(action);
        taken.setDecision(decision);
        taken.setReason(reason == null || reason.isBlank() ? null : reason);
        taken.setCompletedBy(me().map(Me::email).orElse("system"));
        taken.setActedAt(Instant.now());
        return store.insert(taken);
    }

    /**
     * Lets one more pool decide an open step, as an alternative to its approvers: escalation and reassignment. Files the
     * step for them in My approvals and returns their pool keys; the maker and earlier-level approvers stay excluded.
     */
    List<String> addAlternative(WorkflowStep step, Gate.Leaf leaf, BaobabDocument record, String why, String maker) {
        return add(step, leaf, record, why, maker, null);
    }

    /**
     * Lets one person take a place in one group of a step's approvers (reassignment): they count toward that group as
     * a member would, and the group still needs as many approvals as before. Returns their pool keys.
     */
    List<String> addSeat(WorkflowStep step, String person, int group, BaobabDocument record, String why, String maker) {
        return add(step, new Gate.Leaf(Gate.Pool.USER, person, Gate.Need.ONE, 1, null), record, why, maker, group);
    }

    private List<String> add(WorkflowStep step, Gate.Leaf leaf, BaobabDocument record, String why, String maker, @Nullable Integer group) {
        Snapshot snapshot = snapshot(step);
        Set<String> pool = people.remember(leaf, record, snapshot.excluded(), maker);
        List<String> added = new ArrayList<>();
        for (String key : people.keysOf(leaf, pool)) if (!snapshot.keys().contains(key)) added.add(key);
        List<Extra> extra = new ArrayList<>(snapshot.extra());
        extra.add(new Extra(leaf.pool().name().toLowerCase(Locale.ROOT), leaf.value(), pool, why, group));
        List<String> keys = new ArrayList<>(snapshot.keys());
        keys.addAll(added);
        step.setSnapshot(write(new Snapshot(snapshot.leaves(), snapshot.excluded(), keys, extra)));
        store.save(step);
        for (String key : added) {
            WorkflowStepPool row = new WorkflowStepPool();
            row.setStep(step.getName());
            row.setInstance(step.getInstance());
            row.setReferenceType(step.getReferenceType());
            row.setReferenceName(step.getReferenceName());
            row.setState(step.getState());
            row.setPoolKey(key);
            row.setStatus(WorkflowStep.OPEN);
            row.setEnteredAt(Instant.now());
            row.setDueAt(step.getDueAt());
            store.insert(row);
        }
        return added;
    }

    /** Approvers a leaf names right now, for notices that are not the step's own pool (on_overdue notify). */
    List<String> keysFor(Gate.Leaf leaf, BaobabDocument record, String maker) {
        return people.keysOf(leaf, people.remember(leaf, record, Set.of(), maker));
    }

    /** The step's gate: its state's approvers, or any of them and the people it was escalated or reassigned to. */
    private static Gate gate(WorkflowDefinition.State state, Snapshot snapshot) {
        if (snapshot.extra().stream().allMatch(extra -> extra.group() != null)) return state.approvers();
        List<Gate> options = new ArrayList<>();
        options.add(state.approvers());
        for (Extra extra : snapshot.extra()) if (extra.group() == null)
            options.add(new Gate.Leaf(Gate.Pool.valueOf(extra.pool().toUpperCase(Locale.ROOT)), extra.value(), Gate.Need.ONE, 1, null));
        return new Gate.AnyOf(options);
    }

    private static List<Set<String>> remembered(Snapshot snapshot) {
        List<Set<String>> all = new ArrayList<>(snapshot.leaves());
        for (Extra extra : snapshot.extra()) {
            if (extra.group() == null) all.add(extra.people());
            else if (extra.group() < all.size() && all.get(extra.group()) != null && extra.people() != null) {
                Set<String> seated = new LinkedHashSet<>(all.get(extra.group()));
                seated.addAll(extra.people());
                all.set(extra.group(), seated);
            }
        }
        return all;
    }

    /** People who took a place in a group, by the group's place among the step's approver lines. */
    private static Map<Integer, Set<String>> seats(Snapshot snapshot) {
        Map<Integer, Set<String>> seats = new HashMap<>();
        for (Extra extra : snapshot.extra())
            if (extra.group() != null && extra.people() != null) seats.computeIfAbsent(extra.group(), group -> new LinkedHashSet<>()).addAll(extra.people());
        return seats;
    }

    /**
     * True when the people now in a review step's groups cannot get it through even if every one of them approved:
     * they left, lost the role, or too few remain who did not start it or approve another level.
     */
    boolean nobodyCanDecide(WorkflowDefinition.State state, WorkflowStep step, BaobabDocument record, List<WorkflowAction> decisions) {
        if (state.kind() != WorkflowDefinition.Kind.REVIEW || state.approvers() == null) return false;
        Snapshot snapshot = snapshot(step);
        Gate gate = gate(state, snapshot);
        List<String> approvers = new ArrayList<>();
        List<String> rejecters = new ArrayList<>();
        for (WorkflowAction decision : decisions) {
            if ("approve".equals(decision.getDecision())) approvers.add(decision.getCompletedBy());
            if ("reject".equals(decision.getDecision())) rejecters.add(decision.getCompletedBy());
        }
        GateEvaluator.People staff = people.staffing(gate, record, remembered(snapshot), snapshot.excluded(), seats(snapshot));
        return GateEvaluator.evaluate(gate, staff, approvers, rejecters).outcome() == GateEvaluator.Outcome.FAILED;
    }

    /** Pool keys of the people still to decide: the step's keys, less the people who already voted. */
    /**
     * Who to tell that a step is still waiting: the remembered people who have not decided and may decide, never the
     * maker or someone who already did. A group too large to remember (more than {@link WorkflowPeople#REMEMBERED})
     * is told as a role.
     */
    List<String> waitingKeys(WorkflowStep step) {
        Set<String> voted = new LinkedHashSet<>();
        for (WorkflowAction decision : store.decisions(step.getName()))
            if (VOTES.contains(decision.getDecision())) voted.add(decision.getCompletedBy());
        Snapshot snapshot = snapshot(step);
        boolean allRemembered = !snapshot.leaves().isEmpty() && snapshot.leaves().stream().allMatch(Objects::nonNull);
        if (!allRemembered)
            return snapshot.keys().stream().filter(key -> !voted.contains(key.startsWith("user:") ? key.substring(5) : key)).toList();
        Set<String> people = new LinkedHashSet<>();
        snapshot.leaves().forEach(people::addAll);
        for (Extra extra : snapshot.extra()) if (extra.people() != null) people.addAll(extra.people());
        people.removeAll(voted);
        people.removeAll(snapshot.excluded());
        return people.stream().map(email -> "user:" + email).toList();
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
        excluded.addAll(store.approversOfOtherLevels(instance.getReferenceType(), instance.getReferenceId(), instance.getRevision(), state));
        return excluded;
    }

    private String waitingFor(GateEvaluator.Result evaluation, String documentType) {
        List<String> parts = new ArrayList<>();
        for (GateEvaluator.LeafStatus leaf : evaluation.leaves())
            if (leaf.approved() < leaf.need() && !leaf.failed()) parts.add(names.describe(leaf.leaf(), documentType));
        return parts.isEmpty() ? "the approvers" : String.join(" and ", parts);
    }

    record Snapshot(List<Set<String>> leaves, Set<String> excluded, List<String> keys, List<Extra> extra) {}

    /**
     * People added to a step: who, the people remembered and why. With no group they may decide the step alone
     * (escalation); with a group they take a place in that group of approvers (reassignment).
     */
    record Extra(String pool, String value, Set<String> people, String why, @Nullable Integer group) {}

    private Snapshot snapshot(WorkflowStep step) {
        if (step == null || step.getSnapshot() == null || step.getSnapshot().isBlank()) return new Snapshot(List.of(), Set.of(), List.of(), List.of());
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
        List<Extra> extra = new ArrayList<>();
        for (JsonNode one : node.path("extra")) {
            Set<String> people = one.path("people").isArray() ? new LinkedHashSet<>() : null;
            if (people != null) one.path("people").forEach(person -> people.add(person.asString()));
            Integer group = one.path("group").isInt() ? one.path("group").asInt() : null;
            extra.add(new Extra(one.path("pool").asString(""), one.path("value").asString(""), people, one.path("why").asString(""), group));
        }
        return new Snapshot(leaves, excluded, keys, extra);
    }

    private String write(Snapshot snapshot) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("leaves", snapshot.leaves());
        json.put("excluded", snapshot.excluded());
        json.put("keys", snapshot.keys());
        if (!snapshot.extra().isEmpty()) json.put("extra", snapshot.extra());
        return mapper.writeValueAsString(json);
    }
}

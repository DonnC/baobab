package com.baobab.core.workflow;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * A parsed workflow file ({@code baobab/workflows/*.workflow.json}). Immutable: a published version never changes,
 * and records keep the version they started with. Read it with {@link WorkflowDefinitionParser}.
 */
public record WorkflowDefinition(
        String name,
        String document,
        String description,
        List<List<Object>> appliesWhen,
        Visibility visibility,
        List<String> materialFields,
        String stateField,
        List<State> states,
        List<Transition> transitions,
        Notify notices,
        boolean revisable) {

    public static final String DEFAULT_STATE_FIELD = "workflow_state";

    public enum Kind {
        /** The maker fills it in; the first state of every workflow. */
        DRAFT,
        /** Approvers decide; business fields are locked. */
        REVIEW,
        /** Returned to the maker to change; resubmitting starts a new revision. */
        CORRECTIONS,
        /** Done: approved or rejected. */
        FINAL
    }

    /** Who the record is shared with as it moves: the people of each step as it opens, or everyone in the workflow from the start. */
    public enum Visibility { PARTICIPANTS, EVERYONE_IN_WORKFLOW }

    /** What a transition's action means. */
    public enum Decision {
        /** Counts toward the state's approvers; moves on when they are met. */
        APPROVE,
        /** Counts toward rejections; moves when the approvers can no longer be met (one rejection by default). */
        REJECT,
        /** Sends it back at once, by any one approver. */
        RETURN,
        /** A maker's move out of draft or corrections, such as Submit. */
        MOVE
    }

    /** What happens after a return, once the request comes back through the target state. */
    public enum Then {
        NONE,
        /** It walks every level again from the target. */
        RESTART,
        /** After the target answers, it jumps straight back to the state that returned it, unless material fields changed. */
        BACK_TO_RETURNER
    }

    /**
     * What happens when a review state passes its due time. Waiting approvers are always told; {@code tell} (the file's "notify") tells more
     * people, {@code escalateTo} lets another pool decide as well, and {@code action} is a move the timer takes, never
     * an approval.
     */
    /**
     * Who hears what. {@code finishToDeciders}: when the request is finally approved or rejected, everyone who decided
     * a step hears it, not only the maker (on by default; {@code "notify": {"on_finish": "maker"}} turns it off).
     */
    public record Notify(boolean finishToDeciders) {
        public static final Notify DEFAULT = new Notify(true);
    }

    /** Who may reassign a waiting step: only people who manage the workflow, or also a waiting approver's superior. */
    public enum ReassignBy { MANAGERS, SUPERIORS }

    /**
     * {@code tellSuperiors}: the superior of each person still to decide hears that they missed the due time. A notice
     * only; the step stays with them unless {@code escalateTo} or {@code action} says otherwise.
     */
    public record Overdue(List<Gate.Leaf> tell, Gate.@Nullable Leaf escalateTo, @Nullable String action, boolean tellSuperiors) {
        public Overdue {
            tell = tell == null ? List.of() : List.copyOf(tell);
        }
    }

    public record State(String name, Kind kind, @Nullable Gate approvers, @Nullable Duration due, List<String> editable,
            @Nullable String editableBy, String help, String outcome, @Nullable Duration remindBefore, @Nullable Overdue overdue,
            ReassignBy reassignBy, boolean submits) {
        /** A state as before final documents: reaching it does not submit the record. */
        public State(String name, Kind kind, @Nullable Gate approvers, @Nullable Duration due, List<String> editable,
                     @Nullable String editableBy, String help, String outcome, @Nullable Duration remindBefore,
                     @Nullable Overdue overdue, ReassignBy reassignBy) {
            this(name, kind, approvers, due, editable, editableBy, help, outcome, remindBefore, overdue, reassignBy, false);
        }

        public boolean isFinal() {
            return kind == Kind.FINAL;
        }

        /** Whether the maker or anyone who may edit the record moves it, rather than approvers. */
        public boolean makerState() {
            return kind == Kind.DRAFT || kind == Kind.CORRECTIONS;
        }
    }

    /** One possible move. {@code when} (field conditions) or {@code whenRule} (an app {@link WorkflowCondition}) picks among moves with the same action. */
    public record Transition(int index, List<String> from, String action, String to, List<List<Object>> when, @Nullable String whenRule,
            Then then, boolean reason, @Nullable String check, @Nullable String by, String help) {
        public boolean conditional() {
            return !when.isEmpty() || whenRule != null;
        }
    }

    public Optional<State> state(String name) {
        return states.stream().filter(state -> state.name().equals(name)).findFirst();
    }

    public State requireState(String name) {
        return state(name).orElseThrow(() -> new IllegalStateException("Workflow " + this.name + " has no state " + name));
    }

    public State first() {
        return states.getFirst();
    }

    /** The moves out of a state for one action, in the order written. */
    public List<Transition> moves(String from, String action) {
        return transitions.stream().filter(t -> t.from().contains(from) && t.action().equals(action)).toList();
    }

    /** The actions out of a state, in the order first written. */
    public List<String> actions(String from) {
        Set<String> actions = new LinkedHashSet<>();
        transitions.stream().filter(t -> t.from().contains(from)).forEach(t -> actions.add(t.action()));
        return new ArrayList<>(actions);
    }

    /**
     * Whether this move ends the request as approved straight from a step its maker works on (draft or corrections),
     * with no reviewer deciding: the maker would approve their own request.
     */
    public boolean approvesWithoutReview(Transition move, String from) {
        State target = requireState(move.to());
        return requireState(from).makerState() && target.isFinal() && "approved".equals(target.outcome());
    }

    /** What a move means, from the states it joins. */
    public Decision decision(Transition move, String from) {
        State source = requireState(from);
        if (source.makerState()) return Decision.MOVE;
        State target = requireState(move.to());
        if (move.then() != Then.NONE || target.makerState() || states.indexOf(target) < states.indexOf(source) && !target.isFinal())
            return Decision.RETURN;
        if (target.isFinal() && "rejected".equals(target.outcome())) return Decision.REJECT;
        return Decision.APPROVE;
    }

    /** The decision an action has in a state; every move of one action in one state means the same. */
    public Decision decision(String from, String action) {
        List<Transition> moves = moves(from, action);
        return moves.isEmpty() ? Decision.MOVE : decision(moves.getFirst(), from);
    }

    /**
     * A final state's outcome as written, lower case, or empty when none is written. A name never decides it: "Denied"
     * or "Not eligible" could mean anything in another language or business, so the workflow must say.
     */
    public static String outcomeOf(@Nullable String written) {
        return written == null || written.isBlank() ? "" : written.trim().toLowerCase(Locale.ROOT);
    }

    /** A first guess for a new final step's outcome, offered to the person, who confirms or changes it; never applied silently. */
    public static String suggestedOutcome(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("reject") || lower.contains("declin") || lower.contains("cancel") || lower.contains("denied")
                || lower.contains("withdraw") ? "rejected" : "approved";
    }
}

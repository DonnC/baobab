package com.baobab.core.workflow;

import com.baobab.core.document.BaobabDocument;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.LinkedHashMap;
import com.baobab.core.document.Stage;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Approval workflows from app code: {@code Baobab.workflow().act(loan, "Approve", Act.reason("Within limit"))}. Desk,
 * REST, portals and the assistant use the same service, as the signed-in user, with the same checks.
 *
 * <p>A record gets its workflow when it is created, if its document has one. {@link #act} is the only way its state
 * changes; a normal save cannot change the state field, or business fields while the record is in review.</p>
 */
public interface BaobabWorkflows {

    /** Where the record is and what the current user may do, or empty when it has no workflow. */
    Optional<Status> status(String documentType, String name);

    /** Takes an action. Approvals are counted and move the record once the state's approvers are met. */
    Result act(String documentType, String name, String action, Act act);

    /** History by round, newest first, 50 steps a page; only for people who may read the record. */
    Journey journey(String documentType, String name, int page);

    /**
     * Up to 20 people the current user may give the record's waiting step to with Reassign, matching {@code query}
     * (name or email; empty for the first ones): anyone active for someone who manages the workflow, their team for a
     * superior. Empty when the user can't reassign it.
     */
    List<Person> reassignChoices(String documentType, String name, @Nullable String query);

    /** A person offered for a step: email and full name. */
    record Person(String email, String name) {}

    /** The path a record with these values would take, and who would approve each level. Changes nothing. */
    Route preview(String documentType, Map<String, Object> values);

    /**
     * What is waiting for the current user, oldest due first. One call looks at up to 5,000 open steps; past that a
     * page can come back short, and {@link #pendingCount()} says whether there is more.
     */
    List<Task> pending(Pending query);

    /** How many requests wait for the current user; {@code more} when there are more than were counted. */
    Count pendingCount();

    /** Decisions the current user made, newest first, on records they may still read. Limit 1 to 100. */
    List<Done> decided(int limit, int offset);

    /** The same action on up to 100 records of one type, each on its own; one result each. */
    default List<Result> actMany(String documentType, List<String> names, String action, Act act) {
        Map<String, String> each = new LinkedHashMap<>();
        names.forEach(name -> each.put(name, act.expectedStep()));
        return actMany(documentType, each, action, act);
    }

    /**
     * The same action on up to 100 records of one type, each on its own. Each name maps to the step its caller saw (a
     * {@link Task#step()}), or null; a record that moved on since is skipped as stale, as {@link Act#expectedStep()}
     * does for one record. Hold, Release and Reassign are refused here: they are done one record at a time.
     */
    List<Result> actMany(String documentType, Map<String, String> expectedSteps, String action, Act act);

    /** The published workflow of a document type. */
    Optional<WorkflowDefinition> definition(String documentType);

    /** Problems a workflow file has; empty when it would publish. */
    List<String> validate(JsonNode file);

    /**
     * Where a record stands in the framework's words: draft, in review, returned, approved, rejected, submitted,
     * cancelled. Read from the record and the cached workflow, so it is cheap enough for hooks; works for documents
     * with a workflow, final documents, both or neither. The record is used as given, with no permission check.
     */
    Stage stage(BaobabDocument record);

    /** The same, for a record the signed-in user may read. */
    Stage stage(String documentType, String name);

    default Optional<Status> status(BaobabDocument record) {
        return status(record.getResourceType(), record.getName());
    }

    default Result act(BaobabDocument record, String action, Act act) {
        return act(record.getResourceType(), record.getName(), action, act);
    }

    /**
     * How an action is taken. {@code expectedStep} refuses the action if someone moved the record first; {@code key}
     * makes a repeated request return the first result instead of acting twice.
     */
    record Act(@Nullable String reason, @Nullable String expectedStep, @Nullable String key, @Nullable String to, @Nullable Integer group) {
        public Act(@Nullable String reason, @Nullable String expectedStep, @Nullable String key) {
            this(reason, expectedStep, key, null, null);
        }

        public Act(@Nullable String reason, @Nullable String expectedStep, @Nullable String key, @Nullable String to) {
            this(reason, expectedStep, key, to, null);
        }

        public static Act none() {
            return new Act(null, null, null);
        }

        /** The person a {@link #REASSIGN} gives the step to, by email. */
        public Act to(String email) {
            return new Act(reason, expectedStep, key, email, group);
        }

        /**
         * For a {@link #REASSIGN} on a step with several groups of approvers: which group, by its place in
         * {@link Status#needed()}, the person counts toward. They take one place in it; the rest still decide.
         */
        public Act toward(int group) {
            return new Act(reason, expectedStep, key, to, group);
        }

        public static Act reason(String reason) {
            return new Act(reason, null, null);
        }

        public Act expecting(String step) {
            return new Act(reason, step, key, to, group);
        }

        public Act key(String key) {
            return new Act(reason, expectedStep, key, to, group);
        }
    }

    /** Pauses a step: nobody may act and its due time stops until {@link #RELEASE}. Needs a reason. */
    String HOLD = "Hold";
    /** Ends a hold; the due time moves on by the time it was held. */
    String RELEASE = "Release";
    /** Lets one more person decide the step, given with {@link Act#to}. Needs a reason. */
    String REASSIGN = "Reassign";
    /**
     * Sends an approved request back to its first step for a new approval, when its workflow says {@code "revisable": true}.
     * Anyone who may change the record can; they become the maker of the new round, and the earlier approval stays in
     * the journey. Done one request at a time.
     */
    String REVISE = "Revise";

    /** One requirement still to meet: "2 of Credit Committee, 1 done". */
    record Needed(String who, int need, int done) {}

    /** An action the current user may take now. {@code decision} is approve, reject, return or move. */
    record Action(String action, String decision, boolean reason, String help) {}

    /**
     * {@code myPart}: {@code maker}, {@code approver}, {@code delegate} (deciding for {@code onBehalfOf}), {@code decided},
     * {@code viewer}. {@code manage} lists Hold, Release and Reassign when the current user manages this document's
     * workflows. {@code returned} holds the reason
     * and who returned it, while the record is back with its maker.
     */
    record Status(String workflow, int version, String state, String kind, int round, int revision, @Nullable String step,
            @Nullable Instant since, @Nullable Instant due, String status, @Nullable String outcome, String help,
            List<Needed> needed, @JsonProperty("my_part") String myPart, @Nullable String why, List<Action> actions, @Nullable Returned returned,
            @Nullable Held held, @JsonProperty("on_behalf_of") @Nullable String onBehalfOf, List<String> manage) {}

    /** A step on hold: since when, why, and who held it. */
    record Held(Instant since, String reason, String by) {}

    record Returned(String by, String reason, String from) {}

    /** {@code moved} is false when the action was counted but the state's approvers are not met yet. */
    record Result(@JsonProperty("document_type") String documentType, String name, String action, boolean ok, boolean moved, String state,
            @Nullable String error, @Nullable String message) {}

    /** One decision; {@code name} is the person's display name when they have one. */
    record Decision(String by, @Nullable String name, String action, String decision, @Nullable String reason, Instant at,
            @JsonProperty("acted_by") @Nullable String actedBy) {}

    record Step(String step, String state, int round, int revision, String status, @Nullable String outcome,
            Instant entered, @Nullable Instant closed, List<Decision> decisions) {}

    record Journey(List<Step> steps, boolean more) {}

    record RouteStep(String state, String kind, String approvers, @Nullable String due, @Nullable String note) {}

    record Route(String workflow, List<RouteStep> steps) {}

    /**
     * A request waiting for the current user. {@code step} identifies the round they see, for {@link #actMany};
     * {@code approve} is the button that approves at this step, or null when there is none.
     */
    /**
     * A request waiting for the current user. {@code summary} holds up to three of the document's list columns the
     * user may read, label to value, such as the amount, so a queue can be judged without opening each request.
     */
    record Task(@JsonProperty("document_type") String documentType, String name, String title, String state, int round, Instant entered, @Nullable Instant due,
            boolean overdue, String step, @Nullable String approve, Map<String, Object> summary) {}

    /**
     * Open requests of the document types the current user manages workflows for (the document's {@code workflow}
     * action), oldest first: for finding work that is held, late, back with its maker or that nobody can decide.
     */
    List<Request> requests(Requests query);

    /** Which open requests to list. */
    enum Problem {
        /** Every open request. */
        ALL,
        /** Put on hold. */
        HELD,
        /** Past its due time. */
        OVERDUE,
        /** Returned to the person who started it for changes. */
        WITH_MAKER,
        /** Nobody now in its approver groups can still get it through: everyone left, or too few remain. */
        NO_APPROVER
    }

    record Requests(@Nullable String documentType, Problem problem, int limit, int offset) {
        public static Requests all() {
            return new Requests(null, Problem.ALL, 50, 0);
        }

        public Requests with(Problem problem) {
            return new Requests(documentType, problem, limit, offset);
        }

        public Requests of(String documentType) {
            return new Requests(documentType, problem, limit, offset);
        }
    }

    /**
     * An open request: where it is ({@code kind} draft, review or corrections), who started it, since when, its due
     * time, the hold reason if held, who it waits for in words, and whether nobody can decide it.
     */
    record Request(@JsonProperty("document_type") String documentType, String name, String title, String state, String kind,
            @Nullable String maker, Instant entered, @Nullable Instant due, boolean overdue, @Nullable String held,
            @JsonProperty("waiting_for") String waitingFor, @JsonProperty("no_approver") boolean noApprover) {}

    record Count(long count, boolean more) {}

    /** A decision the current user made: on what, in which state, and when. */
    record Done(@JsonProperty("document_type") String documentType, String name, String title, String state, String action,
            String decision, @Nullable String reason, Instant at) {}

    /** A page of My approvals, optionally for one document type or only what is overdue. Limit 1 to 100. */
    /**
     * What My approvals asks for. {@code state} keeps one step, such as Credit Committee; {@code search} keeps requests
     * whose title or name contains the text, ignoring case.
     */
    record Pending(@Nullable String documentType, boolean overdueOnly, int limit, int offset, @Nullable String state, @Nullable String search) {
        public Pending(@Nullable String documentType, boolean overdueOnly, int limit, int offset) {
            this(documentType, overdueOnly, limit, offset, null, null);
        }

        public static Pending mine() {
            return new Pending(null, false, 50, 0);
        }

        public Pending of(String documentType) {
            return new Pending(documentType, overdueOnly, limit, offset, state, search);
        }

        public Pending overdue() {
            return new Pending(documentType, true, limit, offset, state, search);
        }

        public Pending at(String state) {
            return new Pending(documentType, overdueOnly, limit, offset, state, search);
        }

        public Pending matching(String search) {
            return new Pending(documentType, overdueOnly, limit, offset, state, search);
        }

        public Pending page(int limit, int offset) {
            return new Pending(documentType, overdueOnly, limit, offset, state, search);
        }
    }
}

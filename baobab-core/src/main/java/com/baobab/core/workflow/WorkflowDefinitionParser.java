package com.baobab.core.workflow;

import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.utils.BaobabConditions;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a workflow file and checks everything that does not need the server: states, kinds, approvers, routes, order
 * and reachability. Every problem is reported at once. The server adds what needs it: that the document, its fields
 * and the named app rules exist.
 */
public final class WorkflowDefinitionParser {
    private static final Pattern DURATION = Pattern.compile("(\\d+)\\s*([mhdw])");
    private static final Pattern PERCENT = Pattern.compile("(\\d{1,3})%");
    private static final Set<String> STATE_KEYS = Set.of("name", "kind", "editable_by", "editable", "due", "approvers", "help", "outcome",
            "remind_before", "on_overdue", "reassign_by", "submits");
    private static final Set<String> OVERDUE_KEYS = Set.of("notify", "escalate_to", "action", "notify_superiors");
    private static final Set<String> MOVE_KEYS = Set.of("from", "action", "to", "when", "then", "reason", "check", "by", "help");
    private static final Set<String> TOP_KEYS = Set.of("workflow", "document", "description", "applies_when", "visibility", "material_fields",
            "state_field", "states", "transitions", "notify", "revisable");

    private final List<String> problems = new ArrayList<>();

    /** The definition, or a {@link BaobabWorkflowException} listing every problem. */
    public static WorkflowDefinition parse(JsonNode file) {
        return parse(file, false);
    }

    /**
     * A version that was already published, for records still running on it. Versions published before end steps had
     * to say how they end read it from the step's name, as they did then; new versions must say it.
     */
    public static WorkflowDefinition parsePublished(JsonNode file) {
        return parse(file, true);
    }

    private final boolean published;

    private WorkflowDefinitionParser(boolean published) {
        this.published = published;
    }

    private static WorkflowDefinition parse(JsonNode file, boolean published) {
        WorkflowDefinitionParser parser = new WorkflowDefinitionParser(published);
        WorkflowDefinition definition = parser.read(file);
        if (!parser.problems.isEmpty()) {
            String name = file.path("workflow").asString("(unnamed)");
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.SETUP,
                    "Workflow " + name + " is not valid: " + String.join("; ", parser.problems), parser.problems, null);
        }
        return definition;
    }

    private WorkflowDefinition read(JsonNode file) {
        if (file == null || !file.isObject()) {
            problems.add("the file must be a JSON object");
            return null;
        }
        unknown(file, TOP_KEYS, "the workflow");
        String name = text(file, "workflow");
        String document = text(file, "document");
        if (name.isEmpty()) problems.add("\"workflow\" (its name) is required");
        if (document.isEmpty()) problems.add("\"document\" (the document type it applies to) is required");
        WorkflowDefinition.Visibility visibility = visibility(file.path("visibility").asString("participants"));
        List<List<Object>> appliesWhen = conditions(file.path("applies_when"), "applies_when");
        List<String> material = strings(file.path("material_fields"), "material_fields");
        String stateField = file.path("state_field").asString(WorkflowDefinition.DEFAULT_STATE_FIELD).trim();

        List<WorkflowDefinition.State> states = new ArrayList<>();
        Set<String> names = new HashSet<>();
        if (!file.path("states").isArray() || file.path("states").isEmpty()) problems.add("\"states\" must list at least two states");
        for (JsonNode node : file.path("states")) {
            WorkflowDefinition.State state = state(node);
            if (state == null) continue;
            if (!names.add(state.name())) problems.add("state \"" + state.name() + "\" is written twice");
            states.add(state);
        }
        if (!states.isEmpty()) {
            if (states.getFirst().kind() != WorkflowDefinition.Kind.DRAFT) problems.add("the first state must have kind \"draft\"");
            if (states.stream().noneMatch(WorkflowDefinition.State::isFinal)) problems.add("at least one state must have kind \"final\"");
        }

        List<WorkflowDefinition.Transition> moves = new ArrayList<>();
        int index = 0;
        for (JsonNode node : file.path("transitions")) {
            WorkflowDefinition.Transition move = move(node, index++, names, states);
            if (move != null) moves.add(move);
        }
        if (moves.isEmpty()) problems.add("\"transitions\" must list at least one move");
        WorkflowDefinition definition = new WorkflowDefinition(name, document, file.path("description").asString(""), appliesWhen,
                visibility == null ? WorkflowDefinition.Visibility.PARTICIPANTS : visibility, material, stateField, List.copyOf(states), List.copyOf(moves),
                notify(file.path("notify")), file.path("revisable").asBoolean(false));
        if (problems.isEmpty()) checkRoutes(definition);
        return definition;
    }

    private WorkflowDefinition.State state(JsonNode node) {
        String name = text(node, "name");
        if (name.isEmpty()) {
            problems.add("every state needs a \"name\"");
            return null;
        }
        String where = "state \"" + name + "\"";
        unknown(node, STATE_KEYS, where);
        WorkflowDefinition.Kind kind;
        try {
            kind = WorkflowDefinition.Kind.valueOf(node.path("kind").asString("").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException wrong) {
            problems.add(where + ": \"kind\" must be draft, review, corrections or final");
            return null;
        }
        Gate gate = null;
        if (kind == WorkflowDefinition.Kind.REVIEW) {
            if (node.path("approvers").isMissingNode()) problems.add(where + ": a review state needs \"approvers\"");
            else gate = gate(node.path("approvers"), where);
            if (gate != null && gate.leaves().size() > GateEvaluator.MAX_LEAVES)
                problems.add(where + ": lists more than " + GateEvaluator.MAX_LEAVES + " approver lines; split it into more steps");
        } else if (!node.path("approvers").isMissingNode()) {
            problems.add(where + ": only review states have approvers");
        }
        Duration due = node.path("due").isMissingNode() ? null : duration(node.path("due").asString(""), where);
        String outcome = kind == WorkflowDefinition.Kind.FINAL ? WorkflowDefinition.outcomeOf(node.path("outcome").asString(null)) : "";
        if (published && kind == WorkflowDefinition.Kind.FINAL && outcome.isEmpty()) outcome = WorkflowDefinition.suggestedOutcome(name);
        if (kind == WorkflowDefinition.Kind.FINAL && outcome.isEmpty())
            problems.add(where + ": say how it ends, \"outcome\": \"approved\" or \"rejected\"");
        else if (kind == WorkflowDefinition.Kind.FINAL && !outcome.equals("approved") && !outcome.equals("rejected"))
            problems.add(where + ": \"outcome\" must be approved or rejected");
        String editableBy = node.path("editable_by").asString(null);
        if (editableBy != null && !editableBy.equals("maker") && !editableBy.equals("editors"))
            problems.add(where + ": \"editable_by\" must be maker or editors");
        Duration remind = node.path("remind_before").isMissingNode() ? null : duration(node.path("remind_before").asString(""), where);
        WorkflowDefinition.Overdue overdue = node.path("on_overdue").isMissingNode() ? null : overdue(node.path("on_overdue"), where);
        if ((remind != null || overdue != null) && kind != WorkflowDefinition.Kind.REVIEW)
            problems.add(where + ": only review states have \"remind_before\" and \"on_overdue\"");
        else if ((remind != null || overdue != null) && due == null)
            problems.add(where + ": \"remind_before\" and \"on_overdue\" need a \"due\" time");
        if (remind != null && due != null && remind.compareTo(due) >= 0)
            problems.add(where + ": \"remind_before\" must be shorter than \"due\"");
        String reassign = node.path("reassign_by").asString("managers");
        WorkflowDefinition.ReassignBy reassignBy = WorkflowDefinition.ReassignBy.MANAGERS;
        if ("superiors".equals(reassign)) reassignBy = WorkflowDefinition.ReassignBy.SUPERIORS;
        else if (!"managers".equals(reassign)) problems.add(where + ": \"reassign_by\" must be managers or superiors");
        if (reassignBy == WorkflowDefinition.ReassignBy.SUPERIORS && kind != WorkflowDefinition.Kind.REVIEW)
            problems.add(where + ": only review states have \"reassign_by\"");
        boolean submits = node.path("submits").asBoolean(false);
        if (submits && !(kind == WorkflowDefinition.Kind.FINAL && "approved".equals(outcome)))
            problems.add(where + ": only a final state with \"outcome\": \"approved\" submits the record");
        return new WorkflowDefinition.State(name, kind, gate, due, strings(node.path("editable"), where + " editable"), editableBy,
                node.path("help").asString(""), outcome, remind, overdue, reassignBy, submits);
    }

    private WorkflowDefinition.Notify notify(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return WorkflowDefinition.Notify.DEFAULT;
        if (!node.isObject()) {
            problems.add("\"notify\" must be an object such as {\"on_finish\": \"everyone\"}");
            return WorkflowDefinition.Notify.DEFAULT;
        }
        unknown(node, Set.of("on_finish"), "notify");
        String finish = node.path("on_finish").asString("everyone");
        if (!"everyone".equals(finish) && !"maker".equals(finish)) problems.add("\"notify\" \"on_finish\" must be everyone or maker");
        return new WorkflowDefinition.Notify(!"maker".equals(finish));
    }

    private WorkflowDefinition.@Nullable Overdue overdue(JsonNode node, String where) {
        if (!node.isObject()) {
            problems.add(where + ": \"on_overdue\" must be an object");
            return null;
        }
        unknown(node, OVERDUE_KEYS, where + " on_overdue");
        List<Gate.Leaf> notify = new ArrayList<>();
        JsonNode people = node.path("notify");
        if (!people.isMissingNode()) {
            if (!people.isArray()) problems.add(where + ": \"notify\" lists people such as [{\"role\": \"Branch Manager\"}]");
            else for (JsonNode one : people) {
                Gate leaf = gate(one, where + " notify");
                if (leaf instanceof Gate.Leaf single) notify.add(single);
                else if (leaf != null) problems.add(where + ": \"notify\" lists single roles, users or fields, not groups");
            }
        }
        Gate.Leaf escalate = null;
        if (!node.path("escalate_to").isMissingNode()) {
            Gate leaf = gate(node.path("escalate_to"), where + " escalate_to");
            if (leaf instanceof Gate.Leaf single) escalate = single;
            else if (leaf != null) problems.add(where + ": \"escalate_to\" is one role, user, field or rule");
        }
        String action = node.path("action").asString(null);
        JsonNode superiors = node.path("notify_superiors");
        if (!superiors.isMissingNode() && !superiors.isBoolean()) problems.add(where + ": \"notify_superiors\" is true or false");
        return new WorkflowDefinition.Overdue(notify, escalate, action == null || action.isBlank() ? null : action.trim(), superiors.asBoolean(false));
    }

    private @Nullable Gate gate(JsonNode node, String where) {
        if (!node.isObject()) {
            problems.add(where + ": \"approvers\" must be an object such as {\"role\": \"Branch Manager\"}");
            return null;
        }
        for (String group : List.of("all_of", "any_of")) {
            if (node.has(group)) {
                List<Gate> children = new ArrayList<>();
                if (!node.path(group).isArray() || node.path(group).size() < 2) problems.add(where + ": \"" + group + "\" lists two or more approvers");
                for (JsonNode child : node.path(group)) {
                    Gate gate = gate(child, where);
                    if (gate != null) children.add(gate);
                }
                Gate gate = group.equals("all_of") ? new Gate.AllOf(children) : new Gate.AnyOf(children);
                try {
                    GateEvaluator.countAlternatives(gate);
                } catch (IllegalArgumentException tooMany) {
                    problems.add(where + ": the approvers allow more than " + GateEvaluator.MAX_ALTERNATIVES + " ways through; simplify them");
                }
                return gate;
            }
        }
        Gate.Pool pool = null;
        String value = null;
        for (Gate.Pool candidate : Gate.Pool.values()) {
            String key = candidate.name().toLowerCase(Locale.ROOT);
            if (node.has(key)) {
                if (pool != null) problems.add(where + ": approvers name more than one of role, user, field and rule");
                pool = candidate;
                value = node.path(key).asString("").trim();
            }
        }
        if (node.has("group")) problems.add(where + ": write a committee or group as a role: {\"role\": \"" + node.path("group").asString("") + "\"}");
        if (pool == null || value == null || value.isEmpty()) {
            if (!node.has("group")) problems.add(where + ": approvers need one of role, user, field or rule");
            return null;
        }
        Gate.Need need = need(node.path("need"), where);
        Integer rejectAt = 1;
        JsonNode reject = node.path("reject_at");
        if (!reject.isMissingNode()) {
            if (reject.isString() && reject.asString().equals("none")) rejectAt = null;
            else if (reject.isNumber() && reject.asInt() >= 1) rejectAt = reject.asInt();
            else problems.add(where + ": \"reject_at\" must be a number of 1 or more, or \"none\"");
        }
        String scope = node.path("scope").asString(null);
        if (pool == Gate.Pool.MANAGER && need.counted()) problems.add(where + ": a manager is one person; leave out \"need\"");
        if (need.counted() && (pool == Gate.Pool.USER || pool == Gate.Pool.FIELD))
            problems.add(where + ": \"" + need + "\" needs a role or rule, not a single person");
        return new Gate.Leaf(pool, value, need, rejectAt, scope == null || scope.isBlank() ? null : scope.trim());
    }

    private Gate.Need need(JsonNode node, String where) {
        if (node.isMissingNode()) return Gate.Need.ONE;
        if (node.isNumber() && node.asInt() >= 1) return Gate.Need.of(node.asInt());
        String text = node.asString("").trim();
        if (text.equals("all")) return Gate.Need.everyone();
        Matcher percent = PERCENT.matcher(text);
        if (percent.matches()) {
            int value = Integer.parseInt(percent.group(1));
            if (value >= 1 && value <= 100) return Gate.Need.percent(value);
        }
        problems.add(where + ": \"need\" must be a number of 1 or more, \"all\" or a percentage such as \"51%\"");
        return Gate.Need.ONE;
    }

    private WorkflowDefinition.Transition move(JsonNode node, int index, Set<String> names, List<WorkflowDefinition.State> states) {
        String action = text(node, "action");
        String where = "move " + (index + 1) + (action.isEmpty() ? "" : " (" + action + ")");
        unknown(node, MOVE_KEYS, where);
        if (action.isEmpty()) problems.add(where + ": \"action\" is required");
        List<String> from = node.path("from").isArray() ? strings(node.path("from"), where) : List.of(node.path("from").asString("").trim());
        for (String state : from) {
            if (!names.contains(state)) problems.add(where + ": \"from\" names an unknown state \"" + state + "\"");
            else if (states.stream().anyMatch(s -> s.name().equals(state) && s.isFinal())) problems.add(where + ": nothing moves out of final state \"" + state + "\"");
        }
        String to = text(node, "to");
        if (!names.contains(to)) problems.add(where + ": \"to\" names an unknown state \"" + to + "\"");
        List<List<Object>> when = List.of();
        String whenRule = null;
        if (node.path("when").isString()) whenRule = node.path("when").asString().trim();
        else when = conditions(node.path("when"), where + " when");
        WorkflowDefinition.Then then = WorkflowDefinition.Then.NONE;
        if (node.has("then")) {
            String value = node.path("then").asString("");
            if (value.equals("restart")) then = WorkflowDefinition.Then.RESTART;
            else if (value.equals("back_to_returner")) then = WorkflowDefinition.Then.BACK_TO_RETURNER;
            else problems.add(where + ": \"then\" must be restart or back_to_returner");
        }
        String by = node.path("by").asString(null);
        if (by != null && !by.equals("maker")) problems.add(where + ": \"by\" can only be maker");
        return new WorkflowDefinition.Transition(index, from, action, to, when, whenRule, then, node.path("reason").asBoolean(false),
                node.path("check").asString(null), by, node.path("help").asString(""));
    }

    /** Moves of one action out of one state are tried in order; the last must always apply. Every state must be reachable. */
    private void checkRoutes(WorkflowDefinition definition) {
        Map<String, List<WorkflowDefinition.Transition>> byKey = new LinkedHashMap<>();
        for (WorkflowDefinition.Transition move : definition.transitions())
            for (String from : move.from()) byKey.computeIfAbsent(from + " → " + move.action(), key -> new ArrayList<>()).add(move);
        byKey.forEach((key, moves) -> {
            if (moves.getLast().conditional()) problems.add("\"" + key + "\": the last move must have no \"when\", so one always applies");
            for (int i = 0; i < moves.size() - 1; i++)
                if (!moves.get(i).conditional()) problems.add("\"" + key + "\": a move without \"when\" hides the ones after it");
            String from = key.substring(0, key.indexOf(" → "));
            if (moves.stream().anyMatch(move -> definition.approvesWithoutReview(move, from)))
                problems.add("\"" + key + "\": the person who made the request works on " + from
                        + ", so this button cannot end it as approved; send it to a review step instead");
            Set<WorkflowDefinition.Decision> meanings = new HashSet<>();
            moves.forEach(move -> meanings.add(definition.decision(move, from)));
            if (meanings.size() > 1) problems.add("\"" + key + "\": its moves must all approve, all reject or all return");
            // The reason is asked for before Baobab knows which of these moves applies, so they must agree.
            if (moves.stream().map(WorkflowDefinition.Transition::reason).distinct().count() > 1)
                problems.add("\"" + key + "\": its moves must all ask for a reason, or none of them");
        });
        for (WorkflowDefinition.State state : definition.states()) {
            String timed = state.overdue() == null ? null : state.overdue().action();
            if (timed != null) {
                if (definition.moves(state.name(), timed).isEmpty())
                    problems.add("state \"" + state.name() + "\": on_overdue action \"" + timed + "\" is not a move from it");
                else if (definition.decision(state.name(), timed) == WorkflowDefinition.Decision.APPROVE)
                    problems.add("state \"" + state.name() + "\": on_overdue cannot approve; use a return or a rejection");
            }
            if (state.kind() == WorkflowDefinition.Kind.REVIEW && definition.actions(state.name()).isEmpty())
                problems.add("state \"" + state.name() + "\" has no moves out of it");
            if (state.makerState() && definition.actions(state.name()).isEmpty())
                problems.add("state \"" + state.name() + "\" has no moves out of it");
        }
        Set<String> reached = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>(List.of(definition.first().name()));
        while (!queue.isEmpty()) {
            String state = queue.poll();
            if (!reached.add(state)) continue;
            definition.transitions().stream().filter(t -> t.from().contains(state)).forEach(t -> queue.add(t.to()));
        }
        definition.states().stream().filter(s -> !reached.contains(s.name()))
                .forEach(s -> problems.add("state \"" + s.name() + "\" cannot be reached from \"" + definition.first().name() + "\""));
    }

    private List<List<Object>> conditions(JsonNode node, String where) {
        if (node.isMissingNode() || node.isNull()) return List.of();
        List<List<Object>> conditions = new ArrayList<>();
        if (!node.isArray()) {
            problems.add(where + " must be a list of [field, operator, value]");
            return conditions;
        }
        for (JsonNode condition : node) {
            if (!condition.isArray() || condition.size() != 3) {
                problems.add(where + ": each condition is [field, operator, value]");
                continue;
            }
            String operator = condition.get(1).asString("");
            if (!BaobabConditions.OPERATORS.contains(operator))
                problems.add(where + ": unknown operator \"" + operator + "\" (use " + String.join(" ", BaobabConditions.OPERATORS) + ")");
            List<Object> triple = new ArrayList<>();
            triple.add(condition.get(0).asString(""));
            triple.add(operator);
            triple.add(value(condition.get(2)));
            conditions.add(List.copyOf(triple));
        }
        return List.copyOf(conditions);
    }

    private static Object value(JsonNode node) {
        if (node.isArray()) {
            List<Object> values = new ArrayList<>();
            node.forEach(item -> values.add(value(item)));
            return List.copyOf(values);
        }
        if (node.isNumber()) return node.numberValue();
        if (node.isBoolean()) return node.asBoolean();
        return node.asString("");
    }

    private @Nullable Duration duration(String text, String where) {
        Matcher matcher = DURATION.matcher(text.trim());
        if (!matcher.matches()) {
            problems.add(where + ": times must look like 30m, 4h, 2d or 1w");
            return null;
        }
        long amount = Long.parseLong(matcher.group(1));
        return switch (matcher.group(2)) {
            case "m" -> Duration.ofMinutes(amount);
            case "h" -> Duration.ofHours(amount);
            case "w" -> Duration.ofDays(amount * 7);
            default -> Duration.ofDays(amount);
        };
    }

    private WorkflowDefinition.@Nullable Visibility visibility(String text) {
        return switch (text.trim()) {
            case "participants" -> WorkflowDefinition.Visibility.PARTICIPANTS;
            case "everyone_in_workflow" -> WorkflowDefinition.Visibility.EVERYONE_IN_WORKFLOW;
            default -> {
                problems.add("\"visibility\" must be participants or everyone_in_workflow");
                yield null;
            }
        };
    }

    private List<String> strings(JsonNode node, String where) {
        if (node.isMissingNode() || node.isNull()) return List.of();
        if (!node.isArray()) {
            problems.add(where + " must be a list");
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> values.add(item.asString("").trim()));
        return List.copyOf(values);
    }

    private void unknown(JsonNode node, Set<String> known, String where) {
        for (String key : node.propertyNames()) if (!known.contains(key)) problems.add(where + ": unknown key \"" + key + "\"");
    }

    private static String text(JsonNode node, String key) {
        return node.path(key).asString("").trim();
    }
}

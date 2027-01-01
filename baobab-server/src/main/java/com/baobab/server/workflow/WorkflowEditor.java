package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.regex.Matcher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The guided editor of a Workflow record: its Steps, Approvers and Moves tables become the same JSON an app ships, and
 * JSON that fits the tables becomes rows again. The JSON stays the one thing that is published and versioned; the
 * tables only make writing it easier. Settings the tables do not show (material fields, visibility, applies_when)
 * are kept as they are.
 */
@Component
class WorkflowEditor {
    static final int MAX_ROWS = 100;
    /** The kinds of approver line, by the prefix a Who value carries, such as {@code role:Credit Committee}. */
    static final List<String> KINDS = List.of("role", "field", "rule", "user", "manager");
    private static final Map<String, String> THEN = Map.of("Back to whoever returned it", "back_to_returner", "Start approval again", "restart");
    private static final Set<String> KEPT = Set.of("description", "applies_when", "visibility", "material_fields", "state_field", "revisable");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");
    /** A move's field conditions in the tables, all of which must hold: the first, "_2" and "_3". */
    static final List<String> CONDITIONS = List.of("", "_2", "_3");

    private final ObjectMapper mapper;

    WorkflowEditor(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** The definition the tables describe, keeping {@code base}'s settings the tables do not show. */
    ObjectNode compile(String name, String document, String description, Object steps, Object approvers, Object moves, JsonNode base,
            UnaryOperator<String> personEmail) {
        List<JsonNode> stepRows = rows(steps, "Steps");
        List<JsonNode> approverRows = rows(approvers, "Approvers");
        List<JsonNode> moveRows = rows(moves, "Moves");
        List<String> problems = new ArrayList<>();
        ObjectNode definition = mapper.createObjectNode();
        definition.put("workflow", text(name));
        definition.put("document", text(document));
        if (base != null && base.isObject())
            for (String key : KEPT) if (base.has(key)) definition.set(key, base.get(key));
        if (!text(description).isEmpty()) definition.put("description", text(description));

        Set<String> names = new LinkedHashSet<>();
        Map<String, String> kinds = new HashMap<>();
        for (JsonNode row : stepRows) {
            String step = text(row.path("step_name"));
            if (!names.add(step)) problems.add("Steps: \"" + step + "\" is listed twice");
            kinds.put(step, text(row.path("kind")).toLowerCase(Locale.ROOT));
        }
        for (int i = 0; i < approverRows.size(); i++) {
            String step = text(approverRows.get(i).path("step"));
            if (!names.contains(step)) problems.add("Approvers line " + (i + 1) + ": \"" + step + "\" is not a step");
            else if (!"review".equals(kinds.get(step))) problems.add("Approvers line " + (i + 1) + ": \"" + step + "\" is not a Review step");
        }

        ArrayNode states = definition.putArray("states");
        for (JsonNode row : stepRows) {
            String step = text(row.path("step_name"));
            String kind = kinds.get(step);
            ObjectNode state = states.addObject();
            state.put("name", step);
            state.put("kind", kind);
            if (kind.equals("draft") || kind.equals("corrections")) state.put("editable_by", "maker");
            if (kind.equals("final") && !text(row.path("outcome")).isEmpty()) state.put("outcome", text(row.path("outcome")).toLowerCase(Locale.ROOT));
            if (!text(row.path("due")).isEmpty()) state.put("due", shortTime(text(row.path("due"))));
            List<String> editable = values(row.path("editable_fields"));
            if (!editable.isEmpty()) state.set("editable", mapper.valueToTree(editable));
            if (kind.equals("review")) {
                List<ObjectNode> leaves = new ArrayList<>();
                for (JsonNode line : approverRows) if (step.equals(text(line.path("step")))) leaves.add(leaf(line, personEmail));
                if (leaves.size() == 1) state.set("approvers", leaves.getFirst());
                else if (leaves.size() > 1) {
                    String group = text(row.path("combine")).startsWith("Any") ? "any_of" : "all_of";
                    state.putObject("approvers").set(group, mapper.valueToTree(leaves));
                }
            }
            if (!text(row.path("remind_before")).isEmpty()) state.put("remind_before", shortTime(text(row.path("remind_before"))));
            String escalate = text(row.path("escalate_to"));
            String escalatePerson = text(row.path("escalate_person"));
            String timed = text(row.path("overdue_action"));
            if (!escalate.isEmpty() || !escalatePerson.isEmpty() || !timed.isEmpty()) {
                ObjectNode overdue = state.putObject("on_overdue");
                if (!escalate.isEmpty() || !escalatePerson.isEmpty()) {
                    ObjectNode to = mapper.createObjectNode();
                    to.put("who", escalate);
                    to.put("person", escalatePerson);
                    overdue.set("escalate_to", leaf(to, personEmail));
                }
                if (!timed.isEmpty()) overdue.put("action", timed);
            }
            if (!text(row.path("help")).isEmpty()) state.put("help", text(row.path("help")));
        }

        ArrayNode transitions = definition.putArray("transitions");
        for (JsonNode row : moveRows) {
            ObjectNode move = transitions.addObject();
            List<String> from = values(row.path("from_steps"));
            if (from.size() == 1) move.put("from", from.getFirst());
            else move.set("from", mapper.valueToTree(from));
            move.put("action", text(row.path("action")));
            move.put("to", text(row.path("to_step")));
            if (row.path("needs_reason").asBoolean(false) || "1".equals(text(row.path("needs_reason")))) move.put("reason", true);
            if (row.path("only_maker").asBoolean(false) || "1".equals(text(row.path("only_maker")))) move.put("by", "maker");
            String rule = text(row.path("when_rule"));
            ArrayNode conditions = mapper.createArrayNode();
            for (String suffix : CONDITIONS) {
                String field = text(row.path("when_field" + suffix));
                if (field.isEmpty()) continue;
                String operator = text(row.path("when_operator" + suffix)).isEmpty() ? "=" : text(row.path("when_operator" + suffix));
                ArrayNode condition = conditions.addArray();
                condition.add(field).add(operator);
                String value = text(row.path("when_value" + suffix));
                if (operator.equals("in")) condition.add(mapper.valueToTree(list(value)));
                else if (NUMBER.matcher(value).matches()) condition.add(mapper.valueToTree(new BigDecimal(value)));
                else condition.add(value);
            }
            if (!rule.isEmpty() && !conditions.isEmpty())
                problems.add("Moves: \"" + text(row.path("action")) + "\" uses an app rule and field conditions; choose one");
            else if (!rule.isEmpty()) move.put("when", rule);
            else if (!conditions.isEmpty()) move.set("when", conditions);
            if (!text(row.path("check_rule")).isEmpty()) move.put("check", text(row.path("check_rule")));
            String then = THEN.get(text(row.path("after")));
            if (then != null) move.put("then", then);
            if (!text(row.path("help")).isEmpty()) move.put("help", text(row.path("help")));
        }
        if (!problems.isEmpty()) throw new BaobabValidationException(String.join("; ", problems) + ".");
        return definition;
    }

    /** The guided tables' "Approved by" and "If overdue, also ask" choices, by the kind each picker names. */
    static final Map<String, String> CHOICE_KINDS = Map.of("Role", "role", "Person", "user", "Field on the request", "field",
            "Manager", "manager", "App rule", "rule");

    /**
     * Keeps a row's two ways of naming who in step: the picker the form shows (a type, then a role, person, field,
     * manager or rule) and the {@code kind:value} the definition is built from, which the builder, REST and the
     * assistant send. A chosen type wins; a row without one gets it from the value.
     */
    static void sortChoice(Map<String, Object> row, String whoKey, String personKey, String prefix) {
        String type = row.get(prefix + "_type") instanceof String text ? text.trim() : "";
        String kind = CHOICE_KINDS.get(type);
        if (kind != null) {
            for (String other : List.of("role", "field", "manager", "rule"))
                if (!other.equals(kind)) row.put(prefix + "_" + other, null);
            if (kind.equals("user")) row.put(whoKey, null);
            else {
                row.put(personKey, null);
                String value = row.get(prefix + "_" + kind) instanceof String text ? text.trim() : "";
                row.put(whoKey, value.isEmpty() ? null : kind + ":" + value);
            }
            return;
        }
        String person = row.get(personKey) instanceof String text ? text.trim() : "";
        String who = row.get(whoKey) instanceof String text ? text.trim() : "";
        if (!person.isEmpty()) {
            row.put(prefix + "_type", "Person");
            return;
        }
        if (who.isEmpty()) return;
        int colon = who.indexOf(':');
        String named = colon > 0 ? who.substring(0, colon) : "role";
        String value = colon > 0 ? who.substring(colon + 1).trim() : who;
        CHOICE_KINDS.forEach((label, each) -> {
            if (each.equals(named) && !each.equals("user")) {
                row.put(prefix + "_type", label);
                row.put(prefix + "_" + each, value);
            }
        });
    }

    /** The tables for a definition, or the parts the tables cannot show. */
    Tables decompile(JsonNode definition, UnaryOperator<String> personId) {
        List<String> unsupported = new ArrayList<>();
        ArrayNode steps = mapper.createArrayNode();
        ArrayNode approvers = mapper.createArrayNode();
        ArrayNode moves = mapper.createArrayNode();
        for (JsonNode state : definition.path("states")) {
            String name = state.path("name").asString("");
            String kind = state.path("kind").asString("");
            ObjectNode row = steps.addObject();
            row.put("step_name", name);
            row.put("kind", kind.isEmpty() ? "" : Character.toUpperCase(kind.charAt(0)) + kind.substring(1).toLowerCase(Locale.ROOT));
            if (state.has("due")) row.put("due", plainTime(state.path("due").asString("")));
            if (state.has("editable")) row.set("editable_fields", state.path("editable"));
            if (state.has("help")) row.put("help", state.path("help").asString(""));
            if (state.has("remind_before")) row.put("remind_before", plainTime(state.path("remind_before").asString("")));
            JsonNode overdue = state.path("on_overdue");
            if (overdue.has("notify")) unsupported.add("\"" + name + "\" tells more people when overdue");
            if (overdue.has("action")) row.put("overdue_action", overdue.path("action").asString(""));
            JsonNode escalate = overdue.path("escalate_to");
            for (String type : KINDS)
                if (escalate.has(type)) {
                    if (type.equals("user")) row.put("escalate_person", personId.apply(escalate.path(type).asString("")));
                    else row.put("escalate_to", type + ":" + escalate.path(type).asString(""));
                }
            if (escalate.has("need") || escalate.has("scope")) unsupported.add("\"" + name + "\" escalates with a count or scope");
            String outcome = state.path("outcome").asString("");
            if (!outcome.isEmpty()) row.put("outcome", Character.toUpperCase(outcome.charAt(0)) + outcome.substring(1).toLowerCase(Locale.ROOT));
            String editableBy = state.path("editable_by").asString(null);
            if (editableBy != null && !editableBy.equals("maker")) unsupported.add("\"" + name + "\" is editable by " + editableBy);
            String stateKind = state.path("kind").asString("");
            if (editableBy == null && (stateKind.equals("draft") || stateKind.equals("corrections")))
                unsupported.add("\"" + name + "\" may be submitted by anyone who may edit the record, not only the person who started it");
            JsonNode gate = state.path("approvers");
            if (gate.isMissingNode()) continue;
            List<JsonNode> leaves = new ArrayList<>();
            if (gate.has("all_of") || gate.has("any_of")) {
                row.put("combine", gate.has("any_of") ? "Any one group agree" : "All agree");
                gate.path(gate.has("any_of") ? "any_of" : "all_of").forEach(leaves::add);
            } else leaves.add(gate);
            for (JsonNode leaf : leaves) {
                if (leaf.has("all_of") || leaf.has("any_of")) {
                    unsupported.add("\"" + name + "\" nests approver groups");
                    continue;
                }
                ObjectNode line = approvers.addObject();
                line.put("step", name);
                if (leaf.has("scope")) line.put("scope", leaf.path("scope").asString(""));
                for (String type : KINDS)
                    if (leaf.has(type)) {
                        if (type.equals("user")) line.put("person", personId.apply(leaf.path(type).asString("")));
                        else line.put("who", type + ":" + leaf.path(type).asString(""));
                    }
                line.put("how_many", leaf.has("need") ? leaf.path("need").asString("1") : "1");
                JsonNode reject = leaf.path("reject_at");
                if ("none".equals(reject.asString(""))) line.put("count_rejections", true);
                else if (!reject.isMissingNode()) unsupported.add("\"" + name + "\" ends after " + reject.asString("") + " rejections");
            }
        }
        for (JsonNode transition : definition.path("transitions")) {
            ObjectNode row = moves.addObject();
            String action = transition.path("action").asString("");
            if (transition.path("from").isArray()) row.set("from_steps", transition.path("from"));
            else row.putArray("from_steps").add(transition.path("from").asString(""));
            row.put("action", action);
            row.put("to_step", transition.path("to").asString(""));
            if (transition.path("reason").asBoolean(false)) row.put("needs_reason", true);
            if (transition.has("help")) row.put("help", transition.path("help").asString(""));
            JsonNode when = transition.path("when");
            if (when.isString()) row.put("when_rule", when.asString(""));
            else if (when.size() > CONDITIONS.size()) unsupported.add("\"" + action + "\" has more than " + CONDITIONS.size() + " conditions");
            else for (int i = 0; i < when.size(); i++) {
                JsonNode condition = when.get(i);
                String suffix = CONDITIONS.get(i);
                row.put("when_field" + suffix, condition.path(0).asString(""));
                row.put("when_operator" + suffix, condition.path(1).asString(""));
                row.put("when_value" + suffix, condition.path(2).isArray() ? join(condition.path(2)) : condition.path(2).asString(""));
            }
            if (transition.has("check")) row.put("check_rule", transition.path("check").asString(""));
            String then = transition.path("then").asString("");
            THEN.forEach((label, value) -> { if (value.equals(then)) row.put("after", label); });
            if ("maker".equals(transition.path("by").asString(""))) row.put("only_maker", true);
            if (transition.has("by") && !"maker".equals(transition.path("by").asString("")))
                unsupported.add("\"" + action + "\" is limited to " + transition.path("by").asString(""));
        }
        return new Tables(steps, approvers, moves, List.copyOf(new LinkedHashSet<>(unsupported)));
    }

    /**
     * The workflow in plain words: each step's sentence with its buttons indented below, then a "Check:" line for
     * each warning. Stored as the Workflow's route, shown on its form and read by the assistant.
     */
    static String describe(JsonNode definition) {
        StringBuilder text = new StringBuilder(WorkflowWords.text(definition));
        for (WorkflowWords.Warning warning : WorkflowWords.warnings(definition)) text.append("\nCheck: ").append(warning.message());
        return text.toString();
    }

    private ObjectNode leaf(JsonNode line, UnaryOperator<String> personEmail) {
        ObjectNode leaf = mapper.createObjectNode();
        String person = text(line.path("person"));
        if (!person.isEmpty()) leaf.put("user", personEmail.apply(person));
        else {
            String who = text(line.path("who"));
            int colon = who.indexOf(':');
            String kind = colon > 0 ? who.substring(0, colon) : "";
            if (KINDS.contains(kind)) leaf.put(kind, who.substring(colon + 1).trim());
            else leaf.put("role", who);
        }
        String need = text(line.path("how_many")).toLowerCase(Locale.ROOT);
        if (!need.isEmpty() && !need.equals("1")) {
            if (need.matches("\\d+")) leaf.put("need", Integer.parseInt(need));
            else leaf.put("need", need);
        }
        if (line.path("count_rejections").asBoolean(false) || "1".equals(text(line.path("count_rejections")))) leaf.put("reject_at", "none");
        if (!text(line.path("scope")).isEmpty()) leaf.put("scope", text(line.path("scope")));
        return leaf;
    }

    private List<JsonNode> rows(Object value, String table) {
        List<JsonNode> rows = new ArrayList<>();
        if (value == null) return rows;
        if (value instanceof List<?> list) {
            if (list.size() > MAX_ROWS) throw new BaobabValidationException(table + " can have at most " + MAX_ROWS + " lines.");
            // Saved rows are documents whose values sit in their data; rows sent over REST are plain objects.
            for (Object item : list) rows.add(mapper.valueToTree(item instanceof BaobabDocument row ? row.getData() : item));
        } else {
            JsonNode node = mapper.valueToTree(value);
            if (!node.isArray()) return rows;
            if (node.size() > MAX_ROWS) throw new BaobabValidationException(table + " can have at most " + MAX_ROWS + " lines.");
            node.forEach(rows::add);
        }
        rows.sort(Comparator.comparingInt(row -> row.path("idx").asInt(0)));
        return rows;
    }

    private static final Pattern PLAIN_TIME = Pattern.compile("(\\d+)\\s*(minute|hour|day|week)s?", Pattern.CASE_INSENSITIVE);
    private static final Pattern SHORT_TIME = Pattern.compile("(\\d+)([mhdw])");

    /** "3 days" in the tables becomes "3d" in the definition; "3d" written by hand stays as it is. */
    static String shortTime(String plain) {
        Matcher words = PLAIN_TIME.matcher(plain.trim());
        if (!words.matches()) return plain.trim();
        return words.group(1) + words.group(2).toLowerCase(Locale.ROOT).charAt(0);
    }

    /** "3d" in the definition reads "3 days" in the tables, as the dropdowns offer it. */
    static String plainTime(String time) {
        Matcher parts = SHORT_TIME.matcher(time.trim());
        if (!parts.matches()) return time;
        int amount = Integer.parseInt(parts.group(1));
        String unit = switch (parts.group(2)) { case "m" -> "minute"; case "h" -> "hour"; case "w" -> "week"; default -> "day"; };
        return amount + " " + unit + (amount == 1 ? "" : "s");
    }

    static boolean hasRows(Object... tables) {
        for (Object table : tables) if (table instanceof List<?> list && !list.isEmpty()) return true;
        return false;
    }

    private static String join(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asString("")));
        return String.join(", ", values);
    }

    /** A MultiSelect value: a list, a JSON list in text, or text separated by commas. */
    private List<String> values(JsonNode node) {
        if (node.isArray()) {
            List<String> values = new ArrayList<>();
            node.forEach(item -> { if (!item.asString("").isBlank()) values.add(item.asString("").trim()); });
            return values;
        }
        String text = text(node);
        if (text.startsWith("[")) return values(mapper.readTree(text));
        return list(text);
    }

    private static List<String> list(String value) {
        List<String> values = new ArrayList<>();
        for (String part : value.split(",")) if (!part.isBlank()) values.add(part.trim());
        return values;
    }

    private static String text(Object value) {
        if (value instanceof JsonNode node) return node.isMissingNode() || node.isNull() ? "" : node.asString("").trim();
        return value == null ? "" : value.toString().trim();
    }

    record Tables(ArrayNode steps, ArrayNode approvers, ArrayNode moves, List<String> unsupported) {
    }
}

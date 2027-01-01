package com.baobab.server.workflow;

import com.baobab.core.workflow.WorkflowDefinition;
import java.math.BigDecimal;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A workflow definition in short, plain sentences, for the people who set it up and the people who follow it:
 * what each step waits for, and for each button who presses it and where the request goes. The Workflow form's
 * route, the visual builder and the assistant all show these words, so a workflow reads the same everywhere.
 * Also lists warnings: things that are allowed but are probably mistakes, which never block publishing.
 */
final class WorkflowWords {

    /** One step: a sentence about it, and one sentence per button on it. */
    record Step(String name, String kind, String says, List<Move> moves) {}

    record Move(String action, String to, String decision, String says) {}

    /** Something allowed that is probably a mistake; {@code step} is the step it belongs to, when there is one. */
    record Warning(@Nullable String step, String message) {}

    private final JsonNode definition;
    private final Map<String, JsonNode> states = new HashMap<>();
    private final Set<String> rejectedEnds = new HashSet<>();

    private WorkflowWords(JsonNode definition) {
        this.definition = definition;
        for (JsonNode state : definition.path("states")) {
            String name = state.path("name").asString("");
            states.put(name, state);
            if ("final".equals(kind(name)) && "rejected".equals(WorkflowDefinition.outcomeOf(state.path("outcome").asString(null))))
                rejectedEnds.add(name);
        }
    }

    static List<Step> steps(JsonNode definition) {
        WorkflowWords words = new WorkflowWords(definition);
        List<Step> steps = new ArrayList<>();
        for (JsonNode state : definition.path("states")) {
            String name = state.path("name").asString("");
            List<Move> moves = new ArrayList<>();
            for (JsonNode move : words.movesFrom(name)) {
                String to = move.path("to").asString("");
                String decision = words.decision(name, to);
                moves.add(new Move(move.path("action").asString(""), to, decision, words.move(name, move, decision)));
            }
            steps.add(new Step(name, state.path("kind").asString(""), words.step(state), moves));
        }
        return steps;
    }

    /** The route as text: each step's sentence, then its buttons indented below it. */
    static String text(JsonNode definition) {
        StringBuilder text = new StringBuilder();
        for (Step step : steps(definition)) {
            text.append(step.says()).append('\n');
            for (Move move : step.moves()) text.append("  ").append(move.says()).append('\n');
        }
        return text.toString().stripTrailing();
    }

    static List<Warning> warnings(JsonNode definition) {
        WorkflowWords words = new WorkflowWords(definition);
        List<Warning> warnings = new ArrayList<>();
        Set<String> reached = new HashSet<>();
        for (JsonNode move : definition.path("transitions")) reached.add(move.path("to").asString(""));
        boolean first = true;
        for (JsonNode state : definition.path("states")) {
            String name = state.path("name").asString("");
            String kind = state.path("kind").asString("");
            if (!first && !reached.contains(name))
                warnings.add(new Warning(name, "Nothing leads to " + name + ", so no request can reach it."));
            first = false;
            List<JsonNode> moves = words.movesFrom(name);
            if (!"final".equals(kind) && moves.isEmpty())
                warnings.add(new Warning(name, name + " has no buttons, so a request there can never move on."));
            if ("review".equals(kind)) {
                boolean way = moves.stream().anyMatch(move -> !"approve".equals(words.decision(name, move.path("to").asString(""))));
                if (!moves.isEmpty() && !way)
                    warnings.add(new Warning(name, name + " has no Reject or Return button, so approvers can only approve."));
                if (!state.has("due"))
                    warnings.add(new Warning(name, name + " has no due time, so nobody is reminded when it waits."));
            }
            for (JsonNode move : moves) {
                String decision = words.decision(name, move.path("to").asString(""));
                // back_to_returner is read when a request is sent back; anywhere else it does nothing.
                if ("back_to_returner".equals(move.path("then").asString("")) && !"return".equals(decision))
                    warnings.add(new Warning(name, "\"Then\" on " + move.path("action").asString("") + " does nothing: it only works on a button"
                            + " that sends the request back. Put it on the Return button instead."));
                // A withdrawal by the person who started it needs no reason; a reviewer's reject or return does.
                if (("reject".equals(decision) || "return".equals(decision)) && "review".equals(kind) && !move.path("reason").asBoolean(false))
                    warnings.add(new Warning(name, move.path("action").asString("") + " on " + name
                            + " does not ask for a reason, so the person it goes to will not know why."));
            }
        }
        if (rejectedOnly(words) && !words.states.isEmpty())
            warnings.add(new Warning(null, "No step ends the request as approved."));
        return warnings;
    }

    private static boolean rejectedOnly(WorkflowWords words) {
        return words.states.keySet().stream().filter(name -> "final".equals(words.kind(name))).allMatch(words.rejectedEnds::contains);
    }

    private String step(JsonNode state) {
        String name = state.path("name").asString("");
        String help = state.path("help").asString("");
        String says = switch (state.path("kind").asString("")) {
            case "draft" -> name + ": the request starts here. The person who starts it fills it in.";
            case "corrections" -> name + ": the request is back with the person who started it, to correct.";
            case "final" -> name + (rejectedEnds.contains(name) ? ": the request ends here, rejected." : ": the request ends here, approved.");
            case "review" -> name + ": waits for " + who(state.path("approvers")) + " to decide" + due(state) + "." + overdue(state)
                    + ("superiors".equals(state.path("reassign_by").asString("")) ? " The superior of someone still to decide may give it to someone in their team." : "");
            default -> name + ".";
        };
        return help.isBlank() ? says : says + " " + help;
    }

    private String move(String from, JsonNode move, String decision) {
        String action = move.path("action").asString("");
        String to = move.path("to").asString("");
        // A button being made: say what is missing rather than leave gaps in the sentence.
        if (action.isBlank() || to.isBlank())
            return "A new button" + (action.isBlank() ? "" : " \"" + action + "\"") + ": "
                    + (action.isBlank() && to.isBlank() ? "give it a name and choose the step it goes to."
                    : action.isBlank() ? "give it a name. It goes to " + to + "." : "choose the step it goes to.");
        boolean byMaker = "maker".equals(move.path("by").asString(""));
        String actor = byMaker || "draft".equals(kind(from)) || "corrections".equals(kind(from)) ? "the person who started it"
                : "an approver";
        String subject = approvers(from);
        boolean one = subject.startsWith("a ") || subject.startsWith("an ") || subject.startsWith("the manager") || subject.startsWith("the person")
                || subject.contains("@");
        String verb = "approve".equals(decision) ? subject + (one ? " approves" : " approve") + (action.equalsIgnoreCase("Approve") ? "" : " (" + action + ")")
                : actor + " presses " + action;
        String reason = move.path("reason").asBoolean(false) ? ", giving a reason" : "";
        String when = when(move.path("when"));
        String where = rejectedEnds.contains(to) ? "it ends as " + to
                : "final".equals(kind(to)) ? "it is finished as " + to
                : "corrections".equals(kind(to)) ? "it goes back to " + to + " for changes"
                : "return".equals(decision) || ("move".equals(decision) && "corrections".equals(kind(from))) ? "it goes back to " + to
                : "it moves to " + to;
        String then = switch (move.path("then").asString("")) {
            case "back_to_returner" -> ", and once answered it comes straight back to whoever sent it";
            case "restart" -> ", and approval starts again";
            default -> "";
        };
        return "When " + verb + reason + when + ", " + where + then + ".";
    }

    /** approve, return, reject or move, the same way the builder colours its lines. */
    String decision(String from, String to) {
        String target = kind(to);
        if (rejectedEnds.contains(to)) return "reject";
        if (("corrections".equals(target) || "draft".equals(target)) && !"draft".equals(kind(from))) return "return";
        if ("draft".equals(kind(from)) || "corrections".equals(kind(from))) return "move";
        return "approve";
    }

    private List<JsonNode> movesFrom(String name) {
        List<JsonNode> moves = new ArrayList<>();
        for (JsonNode move : definition.path("transitions")) {
            JsonNode from = move.path("from");
            boolean here = false;
            if (from.isArray()) { for (JsonNode item : from) here |= item.asString("").equals(name); }
            else here = from.asString("").equals(name);
            if (here) moves.add(move);
        }
        return moves;
    }

    private String kind(String name) {
        JsonNode state = states.get(name);
        return state == null ? "" : state.path("kind").asString("");
    }

    /** Who must approve, as the subject of "approve": "a Project Lead", "2 Credit Committee members". */
    private String approvers(String from) {
        JsonNode gate = states.containsKey(from) ? states.get(from).path("approvers") : null;
        if (gate == null || gate.isMissingNode() || gate.has("all_of") || gate.has("any_of")) return "enough approvers";
        // Nobody chosen yet: say so rather than "a ".
        if (gate.isEmpty() || gate.has("role") && gate.path("role").asString("").isBlank()) return "the approvers";
        String need = gate.path("need").asString("1");
        if (gate.has("role")) {
            String role = gate.path("role").asString("");
            return switch (need) {
                case "1" -> article(role) + " " + role;
                case "all" -> "all " + role + " members";
                default -> need.endsWith("%") ? need + " of " + role + " members" : need + " " + role + " members";
            };
        }
        return who(gate);
    }

    /** Who decides a step, as an object: "one Project Lead", "2 of the Credit Committee and one Risk Officer". */
    static String who(JsonNode gate) {
        for (String group : List.of("all_of", "any_of"))
            if (gate.has(group)) {
                List<String> parts = new ArrayList<>();
                gate.path(group).forEach(child -> parts.add(who(child)));
                return String.join(group.equals("all_of") ? " and " : " or ", parts);
            }
        if (gate.isMissingNode() || gate.isEmpty() || gate.has("role") && gate.path("role").asString("").isBlank()) return "approvers not chosen yet";
        String need = gate.path("need").asString("1");
        String people;
        if (gate.has("role")) people = gate.path("role").asString("");
        else if (gate.has("user")) return gate.path("user").asString("");
        else if (gate.has("field")) return "the person in " + label(gate.path("field").asString(""));
        else if (gate.has("manager")) {
            String of = gate.path("manager").asString("");
            return "maker".equals(of) ? "the manager of the person who started it" : "the manager of the person in " + label(of);
        } else if (gate.has("rule")) people = "the people rule " + gate.path("rule").asString("") + " names";
        else return "nobody yet";
        if (gate.has("rule")) return need.equals("1") ? "one of " + people : need + " of " + people;
        return switch (need) {
            case "1" -> "one " + people;
            case "all" -> "every " + people;
            default -> need + " of the " + people + (need.endsWith("%") ? " members" : "");
        };
    }

    private static String due(JsonNode state) {
        if (!state.has("due")) return "";
        String text = " within " + duration(state.path("due").asString(""));
        return state.has("remind_before") ? text + " (with a reminder " + duration(state.path("remind_before").asString("")) + " before)" : text;
    }

    private static String overdue(JsonNode state) {
        JsonNode overdue = state.path("on_overdue");
        if (overdue.isMissingNode() || overdue.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        if (overdue.has("notify")) {
            List<String> people = new ArrayList<>();
            overdue.path("notify").forEach(entry -> people.add(who(entry)));
            parts.add("tells " + String.join(" and ", people));
        }
        if (overdue.path("notify_superiors").asBoolean(false)) parts.add("tells the superior of each person who is late");
        if (overdue.has("escalate_to")) parts.add("lets " + who(overdue.path("escalate_to")) + " decide alone");
        if (overdue.has("action")) parts.add("presses " + overdue.path("action").asString("") + " on its own");
        if (parts.isEmpty()) return "";
        String last = parts.removeLast();
        return " If nobody decides in time, Baobab " + (parts.isEmpty() ? last : String.join(", ", parts) + " and " + last) + ".";
    }

    /** A number as people write it: 5000 for 5E+3, 12.5 for 12.50, grouped when whole: 1,000,000. */
    static String number(BigDecimal raw) {
        BigDecimal plain = raw.stripTrailingZeros();
        return plain.scale() <= 0 ? String.format(Locale.ROOT, "%,d", plain.toBigInteger()) : plain.toPlainString();
    }

    private static String when(JsonNode when) {
        if (when.isString()) return " and rule " + when.asString("") + " agrees";
        if (!when.isArray() || when.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (JsonNode condition : when) {
            JsonNode raw = condition.path(2);
            String value = raw.isArray() ? join(raw) : raw.isNumber() ? number(raw.decimalValue()) : raw.asString("");
            // Large whole numbers read better grouped: 1,000,000.
            if (value.matches("\\d{4,15}")) value = String.format(Locale.ROOT, "%,d", Long.parseLong(value));
            String op = switch (condition.path(1).asString("")) {
                case ">" -> "is more than";
                case ">=" -> "is at least";
                case "<" -> "is less than";
                case "<=" -> "is at most";
                case "!=" -> "is not";
                case "in" -> "is one of";
                case "like" -> "contains";
                case "is" -> "is";
                default -> "is";
            };
            parts.add(label(condition.path(0).asString("")) + " " + op + " " + value);
        }
        return " and " + String.join(" and ", parts);
    }

    private static String duration(String value) {
        return WorkflowEditor.plainTime(value);
    }

    private static String label(String fieldname) {
        String words = fieldname.replace('_', ' ').trim();
        return words.isEmpty() ? fieldname : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static String article(String word) {
        return !word.isEmpty() && "AEIOUaeiou".indexOf(word.charAt(0)) >= 0 ? "an" : "a";
    }

    private static String join(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asString("")));
        return String.join(", ", values);
    }

    /** File wording to the words of the guided editor and builder, in order; each pair is a pattern and its replacement. */
    private static final List<String[]> PLAIN = List.of(
            new String[] {"^state \"([^\"]*)\": ", "Step \"$1\": "},
            new String[] {"^state \"([^\"]*)\" ", "Step \"$1\" "},
            new String[] {"^move (\\d+) \\(([^)]*)\\): ", "Button \"$2\" (row $1 of Buttons): "},
            new String[] {"^move (\\d+): ", "Row $1 of Buttons: "},
            new String[] {"^\"([^\"]*) → ([^\"]*)\": ", "The \"$2\" button on step \"$1\": "},
            new String[] {"a review state needs \"approvers\"", "choose who decides under Approved by"},
            new String[] {"only review states have approvers", "only Review steps have people who decide"},
            new String[] {"say how it ends, \"outcome\": \"approved\" or \"rejected\"", "say how it ends, under Ends as: Approved or Rejected"},
            new String[] {"the last move must have no \"when\", so one always applies",
                    "its last row must have no condition, so the button always leads somewhere"},
            new String[] {"a move without \"when\" hides the ones after it",
                    "a row with no condition comes before other rows, so they never apply; put it last"},
            new String[] {"its moves must all approve, all reject or all return",
                    "all its rows must have the same result: all approve, all reject or all send back"},
            new String[] {"its moves must all ask for a reason, or none of them", "all its rows must ask for a reason, or none of them"},
            new String[] {"has no moves out of it", "has no button leading out of it; add one"},
            new String[] {"cannot be reached from \"([^\"]*)\"", "has no button leading to it from \"$1\""},
            new String[] {"\"action\" is required", "give the button a name"},
            new String[] {"\"to\" names an unknown state \"\"", "choose the step it goes to"},
            new String[] {"\"to\" names an unknown state", "goes to a step that does not exist:"},
            new String[] {"\"from\" names an unknown state", "starts from a step that does not exist:"},
            new String[] {"nothing moves out of final state \"([^\"]*)\"", "starts from \"$1\", an end step; nothing leaves an end step"},
            new String[] {"\"transitions\" must list at least one move", "add at least one button"},
            new String[] {"\"states\" must list at least two states", "add at least two steps"},
            new String[] {"the first state must have kind \"draft\"", "the first step must be a Draft step, where the request is written"},
            new String[] {"at least one state must have kind \"final\"", "add at least one end step (Final)"},
            new String[] {"\"workflow\" \\(its name\\) is required", "give the workflow a name"},
            new String[] {"\"document\" \\(the document type it applies to\\) is required", "choose the document it applies to"},
            new String[] {"\"remind_before\" and \"on_overdue\" need a \"due\" time", "a reminder or an overdue action needs a Due within time"},
            new String[] {"\"remind_before\" must be shorter than \"due\"", "Remind before must be shorter than Due within"},
            new String[] {"approvers need one of role, user, field or rule", "choose who decides under Approved by"},
            new String[] {"a manager is one person; leave out \"need\"", "a manager is one person; leave How many empty"},
            new String[] {"state \"([^\"]*)\"", "step \"$1\""});

    /**
     * A problem in the words the guided editor and the builder use: steps, buttons, conditions and Approved by
     * instead of the file's states, moves, "when" and "approvers". Step and button names stay in quotes, so the
     * builder can still put each problem on its card. Problems with no plain form come back unchanged.
     */
    static String plain(String problem) {
        String out = problem;
        for (String[] rule : PLAIN) out = out.replaceAll(rule[0], rule[1]);
        return out;
    }

    static List<String> plain(List<String> problems) {
        return problems.stream().map(WorkflowWords::plain).toList();
    }
}

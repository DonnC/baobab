package com.baobab.organization.ai;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.organization.api.OrganizationController;
import com.baobab.organization.directory.OrganizationDirectory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Lets the assistant answer questions about the organization: someone's units, who works in a unit (and below), who
 * holds a responsibility, someone's superiors, and who may approve an amount. It goes through the same REST answers,
 * so the user's own limits on Assignment apply. Units themselves are browsed with the framework's browse_tree tool.
 */
@Component
public class OrganizationAiTool implements BaobabAiTool {

    private static final List<String> QUESTIONS = List.of("units_of", "people", "holders", "nearest_holders", "superiors", "authority", "is_in");

    private final OrganizationController answers;

    public OrganizationAiTool(OrganizationController answers) {
        this.answers = answers;
    }

    public String name() { return "ask_organization"; }

    public String description() {
        return "Answers questions about the organization's structure from the Organization app. question is one of: "
                + "units_of (person: their current units), people (unit, below: who works there now, 50 per page with offset), "
                + "holders (unit, responsibility: who holds it there), nearest_holders (unit, responsibility: holders there, or in "
                + "the nearest unit above, such as a committee), superiors (person, levels: their superior and up, nearest first), "
                + "authority (unit, amount: who may approve that amount, going up from the unit until someone's approval limit "
                + "covers it), is_in (person, unit, below). Units may be named by name, code or id; people by email. "
                + "To see the unit tree use browse_tree with OrganizationUnit; to list or count records of a unit and the units "
                + "below it use search_records with [unit_field, \"descendant of or self\", unit].";
    }

    public Map<String, Object> inputSchema() {
        return Map.of("type", "object", "required", List.of("question"), "properties", Map.of(
                "question", Map.of("type", "string", "enum", QUESTIONS),
                "person", Map.of("type", "string", "description", "Email"),
                "unit", Map.of("type", "string", "description", "Unit name, code or id"),
                "responsibility", Map.of("type", "string", "description", "Such as Manager, Head or Credit Committee"),
                "below", Map.of("type", "boolean", "description", "Include units below"),
                "levels", Map.of("type", "integer", "description", "1-10, default 3"),
                "amount", Map.of("type", "number"),
                "offset", Map.of("type", "integer")));
    }

    public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
        return BaobabAiApproval.read(OrganizationDirectory.ASSIGNMENT, "Read the organization: " + input.get("question")
                + (input.get("unit") == null ? "" : " for " + input.get("unit")) + (input.get("person") == null ? "" : " for " + input.get("person")));
    }

    public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
        String question = text(input, "question");
        if (question == null || !QUESTIONS.contains(question))
            throw new BaobabValidationException("question must be one of " + String.join(", ", QUESTIONS) + ".");
        boolean below = Boolean.TRUE.equals(input.get("below"));
        return switch (question) {
            case "units_of" -> answers.unitsOf(required(input, "person"));
            case "people" -> answers.people(required(input, "unit"), below, 50, number(input, "offset", 0));
            case "holders" -> answers.holders(required(input, "unit"), required(input, "responsibility"));
            case "nearest_holders" -> answers.nearestHolders(required(input, "unit"), required(input, "responsibility"));
            case "superiors" -> answers.superiors(required(input, "person"), number(input, "levels", 3));
            case "authority" -> answers.authority(required(input, "unit"), new BigDecimal(required(input, "amount")));
            default -> answers.isIn(required(input, "person"), required(input, "unit"), below);
        };
    }

    private static String text(Map<String, Object> input, String key) {
        Object value = input.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString().trim();
    }

    private static String required(Map<String, Object> input, String key) {
        String value = text(input, key);
        if (value == null) throw new BaobabValidationException("Give " + key + ".");
        return value;
    }

    private static int number(Map<String, Object> input, String key, int fallback) {
        Object value = input.get(key);
        if (value == null) return fallback;
        try { return (int) Double.parseDouble(value.toString()); } catch (NumberFormatException wrong) { return fallback; }
    }
}

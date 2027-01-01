package com.baobab.core.security;

import com.baobab.core.exception.BaobabConfigurationException;
import java.util.Collections;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The relations each document declares, from its app's {@code baobab/relations/<Document>.relations.json}:
 *
 * <pre>{@code
 * {
 *   "document": "PurchaseRequest",
 *   "relations": {
 *     "reviewer": { "label": "Reviewer", "can": ["comment"], "at": { "review": ["comment", "approve"] } },
 *     "auditor":  { "label": "Auditor", "can": [], "at": { "final": ["audit"] } }
 *   }
 * }
 * }</pre>
 *
 * <p>The rules are small and kept in memory: a check reads the person's relations to one record with one indexed
 * query and looks the action up here. Who holds a relation is stored with the record's shares, so a list of the
 * records someone reviews is one database query, with correct pages and totals, however many records there are.</p>
 */
@Component
public class BaobabRelationRules {
    /** Actions a relation cannot grant: reading comes with every relation, and changing or deleting a record stays with roles and Edit shares. */
    public static final Set<String> RESERVED = Set.of("read", "create", "write", "delete", "share", "export", "design", "access");
    /** At most this many relations per document, and actions per relation, so the rules stay something people can read. */
    public static final int MAX_RELATIONS = 20;
    public static final int MAX_ACTIONS = 50;
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,39}");

    private volatile Map<String, Map<String, RelationRule>> byDocument = Map.of();

    /** Whether the document declares any relation, so checks for documents without them cost nothing. */
    public boolean declares(String documentType) {
        return byDocument.containsKey(documentType);
    }

    public Optional<RelationRule> rule(String documentType, String relation) {
        if (relation == null) return Optional.empty();
        return Optional.ofNullable(byDocument.getOrDefault(documentType, Map.of()).get(relation.trim().toLowerCase(Locale.ROOT)));
    }

    /** The document's relations, in the order its file declares them. */
    public List<RelationRule> relations(String documentType) {
        return List.copyOf(byDocument.getOrDefault(documentType, Map.of()).values());
    }

    /** The relations that may do {@code action} at some stage. */
    public List<String> grantingEver(String documentType, String action) {
        String wanted = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        return relations(documentType).stream().filter(rule -> rule.mayEver(wanted)).map(RelationRule::name).toList();
    }

    /** Replaces every document's rules at once, as the files were read. */
    public void replace(Map<String, Map<String, RelationRule>> rules) {
        Map<String, Map<String, RelationRule>> copy = new LinkedHashMap<>();
        rules.forEach((document, relations) -> copy.put(document, Collections.unmodifiableMap(new LinkedHashMap<>(relations))));
        byDocument = Map.copyOf(copy);
    }

    /** One relations file: the document it is for and its relations by name. Throws with every mistake listed. */
    public static Parsed parse(JsonNode file, String source) {
        List<String> problems = new ArrayList<>();
        String document = file.path("document").asString("").trim();
        if (document.isEmpty()) problems.add("\"document\" names the document these relations are for");
        JsonNode relations = file.path("relations");
        if (!relations.isObject() || relations.isEmpty()) problems.add("\"relations\" lists at least one relation");
        Map<String, RelationRule> rules = new LinkedHashMap<>();
        if (relations.isObject()) {
            if (relations.size() > MAX_RELATIONS) problems.add("at most " + MAX_RELATIONS + " relations");
            for (Map.Entry<String, JsonNode> entry : relations.properties()) {
                String name = entry.getKey().trim().toLowerCase(Locale.ROOT);
                String where = "relation \"" + entry.getKey() + "\"";
                if (!NAME.matcher(name).matches()) problems.add(where + ": use lower-case letters, digits and _ (reviewer, line_manager)");
                JsonNode rule = entry.getValue();
                String label = rule.path("label").asString("").trim();
                Set<String> can = actions(rule.path("can"), where + " can", problems);
                Map<String, Set<String>> at = new LinkedHashMap<>();
                JsonNode stages = rule.path("at");
                if (!stages.isMissingNode() && !stages.isObject()) problems.add(where + ": \"at\" maps a state or kind to its actions");
                if (stages.isObject()) for (Map.Entry<String, JsonNode> stage : stages.properties()) {
                    String key = stage.getKey().trim().toLowerCase(Locale.ROOT);
                    if (key.isEmpty()) problems.add(where + ": a stage in \"at\" has no name");
                    at.put(key, actions(stage.getValue(), where + " at " + stage.getKey(), problems));
                }
                rules.put(name, new RelationRule(name, label.isEmpty() ? humanize(name) : label, can, at));
            }
        }
        if (!problems.isEmpty())
            throw new BaobabConfigurationException("Relations " + source + ": " + String.join("; ", problems) + ".");
        return new Parsed(document, rules);
    }

    public record Parsed(String document, Map<String, RelationRule> relations) {}

    private static Set<String> actions(JsonNode node, String where, List<String> problems) {
        Set<String> actions = new LinkedHashSet<>();
        if (node.isMissingNode() || node.isNull()) return actions;
        if (!node.isArray()) {
            problems.add(where + " is a list of actions");
            return actions;
        }
        if (node.size() > MAX_ACTIONS) problems.add(where + ": at most " + MAX_ACTIONS + " actions");
        for (JsonNode value : node) {
            String action = value.asString("").trim().toLowerCase(Locale.ROOT);
            if (action.isEmpty()) continue;
            if (RESERVED.contains(action))
                problems.add(where + ": \"" + action + "\" is not given by a relation (holders can always open the record; editing and deleting need a role or an Edit share)");
            else actions.add(action);
        }
        return actions;
    }

    private static String humanize(String name) {
        String words = name.replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}

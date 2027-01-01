package com.baobab.server.api;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * What a menu, a home page or a picker needs to show a document type: its name, label, app and the flags that decide
 * whether a person can create one or open it on its own. No fields: screens that work with fields read the full
 * definition when they open.
 */
public record BaobabDocumentSummary(
        @JsonProperty("resource_name") String resourceName,
        @JsonProperty("resource_label") String resourceLabel,
        @JsonProperty("module") String module,
        @JsonProperty("single") boolean single,
        @JsonProperty("user_cannot_create") boolean userCannotCreate,
        @JsonProperty("virtual_document") boolean virtualDocument,
        @JsonProperty("child") boolean child,
        @JsonProperty("workflow") boolean workflow) {

    private static final Set<String> CHILD_FIELDS = Set.of("parent", "parenttype", "parentfield");

    /** Summaries of the {@code visible} types, sorted by name. A type is a child when another holds it as table rows. */
    public static List<BaobabDocumentSummary> of(Collection<BResourceDefinition> all, Set<String> visible) {
        return of(all, visible, type -> false);
    }

    /** As {@link #of(Collection, Set)}, marking the types a workflow governs. */
    public static List<BaobabDocumentSummary> of(Collection<BResourceDefinition> all, Set<String> visible,
            Predicate<String> workflow) {
        Set<String> held = all.stream().flatMap(definition -> definition.fields().stream())
                .filter(field -> field.fieldtype() == BFieldType.TABLE && field.options() != null)
                .map(field -> field.options().trim())
                .collect(Collectors.toSet());
        return all.stream()
                .filter(definition -> visible.contains(definition.resourceName()))
                .map(definition -> new BaobabDocumentSummary(definition.resourceName(), definition.resourceLabel(),
                        definition.module(), definition.single(), definition.userCannotCreate(),
                        definition.virtualDocument(), held.contains(definition.resourceName())
                                || definition.fields().stream().map(BFieldDefinition::fieldname).anyMatch(CHILD_FIELDS::contains),
                        workflow.test(definition.resourceName())))
                .sorted(Comparator.comparing(BaobabDocumentSummary::resourceName))
                .toList();
    }
}

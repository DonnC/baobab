package com.baobab.server.report;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.baobab.server.api.RecordTitle;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Shows a Link column as the linked record's title (a project's name, a person's full name) instead of its id, when
 * the person may read that title; otherwise the id stays. Used by reports and list exports.
 */
@Component
public class LinkTitles {
    private final BResourceRegistry registry;
    private final BaobabQueries queries;

    public LinkTitles(BResourceRegistry registry, BaobabQueries queries) {
        this.registry = registry;
        this.queries = queries;
    }

    /** The field the column's linked record is called by, or null to keep it as it is. */
    public BFieldDefinition field(BResourceDefinition root, String expression) {
        BFieldDefinition link = resolve(root, expression);
        if (link == null || link.fieldtype() != BFieldType.LINK || link.options() == null || link.options().isBlank()) return null;
        return registry.find(link.options().trim()).map(target -> target.fields().stream()
                .filter(candidate -> RecordTitle.titleFields(target).contains(candidate.fieldname())).findFirst().orElse(null)).orElse(null);
    }

    /**
     * {@code coalesce(link.title, link)} for a Link column the person may read the title of, so the record's name
     * shows and an unreadable or missing record keeps its id; null when the column is not a Link or has no title.
     */
    public String expression(BResourceDefinition root, String expression) {
        if (expression == null || !expression.matches("[a-z_][a-z0-9_]*(\\.[a-z_][a-z0-9_]*){0,1}")) return null;
        BFieldDefinition link = resolve(root, expression);
        if (link == null || link.fieldtype() != BFieldType.LINK || link.options() == null || link.options().isBlank()) return null;
        BResourceDefinition target = registry.find(link.options().trim()).orElse(null);
        if (target == null) return null;
        for (String title : RecordTitle.titleFields(target)) {
            String path = expression + "." + title;
            try {
                queries.query(new BaobabQuery.Spec(root.resourceName(), List.of(new BaobabQuery.Column("t", path, null)),
                        List.of(), List.of(), List.of(), 1, 0)).sql();
                return "coalesce(" + path + ", " + expression + ")";
            } catch (RuntimeException unreadable) {
                // Not readable for this person: try the next title field, or keep the id.
            }
        }
        return null;
    }

    /** The field a plain field or one-link path names, or null. */
    BFieldDefinition resolve(BResourceDefinition root, String expression) {
        if (expression == null) return null;
        String[] parts = expression.split("\\.");
        BResourceDefinition definition = root;
        BFieldDefinition field = null;
        for (int i = 0; i < parts.length; i++) {
            String name = parts[i];
            field = definition.fields().stream().filter(candidate -> name.equals(candidate.fieldname())).findFirst().orElse(null);
            if (field == null) return null;
            if (i < parts.length - 1) {
                if (field.fieldtype() != BFieldType.LINK || field.options() == null) return null;
                definition = registry.find(field.options().trim()).orElse(null);
                if (definition == null) return null;
            }
        }
        return field;
    }
}

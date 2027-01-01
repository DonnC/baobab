package com.baobab.server.report;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.server.api.RecordTitle;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Shows a Link column as the linked record's title (a project's name, a person's full name) instead of its id, when
 * the person may read that title; otherwise the id stays. Used by reports and list exports.
 */
@Component
public class LinkTitles {
    private final BResourceRegistry registry;
    private final BaobabQueries queries;
    private final ObjectProvider<BaobabReadableRecords> readable;

    public LinkTitles(BResourceRegistry registry, BaobabQueries queries,
            ObjectProvider<BaobabReadableRecords> readable) {
        this.registry = registry;
        this.queries = queries;
        this.readable = readable;
    }

    /**
     * For a summary, which groups by a Link's id (titles can repeat): replaces the ids in these rows with the records'
     * titles afterwards, one read per linked type, as the person may read them. An unreadable record keeps its id.
     */
    public void fill(BResourceDefinition root, List<String> expressions, List<String> names, List<Map<String, Object>> rows) {
        if (rows.isEmpty()) return;
        for (int i = 0; i < expressions.size() && i < names.size(); i++) {
            String expression = expressions.get(i);
            if (expression == null || !expression.matches("[a-z_][a-z0-9_]*(\\.[a-z_][a-z0-9_]*){0,1}")) continue;
            BFieldDefinition link = resolve(root, expression);
            if (link == null || link.fieldtype() != BFieldType.LINK || link.options() == null || link.options().isBlank()) continue;
            BResourceDefinition target = registry.find(link.options().trim()).orElse(null);
            if (target == null) continue;
            String name = names.get(i);
            Set<UUID> ids = new LinkedHashSet<>();
            for (Map<String, Object> row : rows) {
                Object value = row.get(name);
                if (value == null) continue;
                try {
                    ids.add(UUID.fromString(value.toString()));
                } catch (IllegalArgumentException notAnId) {
                    // already a name
                }
            }
            if (ids.isEmpty()) continue;
            Map<String, String> titles = new HashMap<>();
            try {
                readable.getObject().of(target.resourceName()).load(ids)
                        .forEach((id, payload) -> titles.put(id.toString(), RecordTitle.of(target, payload)));
            } catch (BaobabPermissionDeniedException unreadable) {
                continue;
            }
            for (Map<String, Object> row : rows) {
                Object value = row.get(name);
                if (value != null && titles.get(value.toString()) != null && !titles.get(value.toString()).isBlank()) row.put(name, titles.get(value.toString()));
            }
        }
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
        String path = readableTitle(root, expression);
        return path == null ? null : "coalesce(" + path + ", " + expression + ")";
    }

    /**
     * {@code link.title} for a Link column whose title the person may read, or null: not a Link, no title, or a
     * linked type they may not read.
     */
    public String readableTitle(BResourceDefinition root, String expression) {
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
                return path;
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

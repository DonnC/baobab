package com.baobab.server.audit;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Says in Activity what a saved design changed: each setting's new value, and the fields that came or went. */
public final class DesignChanges {
    private DesignChanges() {
    }

    /** @param before the design until now, or null for a new document */
    public static void saved(BResourceDefinition before, BResourceDefinition after) {
        Map<String, Object> changes = new LinkedHashMap<>();
        Map<String, Object> old = before == null ? Map.of() : settings(before);
        settings(after).forEach((setting, value) -> {
            if (!Objects.equals(old.getOrDefault(setting, setting.equals("autoname") ? "" : false), value)) changes.put(setting, value);
        });
        List<String> had = before == null ? List.of() : fieldnames(before);
        List<String> has = fieldnames(after);
        put(changes, "fields_added", has.stream().filter(name -> !had.contains(name)).toList());
        put(changes, "fields_removed", had.stream().filter(name -> !has.contains(name)).toList());
        AuditExecutionContext.action(AuditFields.DOCUMENT_DESIGNED, AuditCategory.DOCUMENT);
        AuditExecutionContext.target(after.resourceName(), null, null);
        AuditExecutionContext.details(changes);
    }

    private static Map<String, Object> settings(BResourceDefinition design) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("autoname", Objects.toString(design.autoname(), ""));
        settings.put("track_changes", design.trackChanges());
        settings.put("track_views", design.trackViews());
        settings.put("user_cannot_create", design.userCannotCreate());
        settings.put("single", design.single());
        settings.put("tree", design.isTree() ? design.tree().toString() : "");
        settings.put("submittable", design.submittable());
        return settings;
    }

    private static List<String> fieldnames(BResourceDefinition design) {
        return design.fields().stream().map(BFieldDefinition::fieldname).toList();
    }

    private static void put(Map<String, Object> changes, String key, List<String> names) {
        if (!names.isEmpty()) changes.put(key, names);
    }
}

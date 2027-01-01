package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Links and final documents. A new link, or a changed one, may not point at a cancelled record: pick the amended copy
 * instead. Links a record already held stay as they were, so history keeps reading.
 *
 * <p>Cost: one read per linked type with changed values, of at most as many ids as the save added, and only for links
 * to final documents. Rows of child tables count too.</p>
 */
final class FinalDocumentLinks {

    private FinalDocumentLinks() {
    }

    static void refuseCancelled(BResourceRegistry registry, DocumentServiceRegistry services, BResourceDefinition definition,
                                BaobabDocument doc, BaobabDocument stored) {
        if (services == null) return;
        Map<String, Set<UUID>> added = new LinkedHashMap<>();
        Map<UUID, String> labels = new LinkedHashMap<>();
        collect(registry, definition, List.of(doc), stored == null ? List.of() : List.of(stored), added, labels, true);
        for (Map.Entry<String, Set<UUID>> target : added.entrySet()) {
            if (target.getValue().isEmpty()) continue;
            var service = services.getServiceByName(target.getKey()).orElse(null);
            if (service == null) continue;
            List<? extends BaobabDocument> cancelled = service.getList(target.getKey(), List.of(
                    new FilterCriterion("id", SqlFilterOperator.IN, new ArrayList<>(target.getValue())),
                    new FilterCriterion(BaobabConstants.FIELD_DOCSTATUS, SqlFilterOperator.EQ, BaobabConstants.DOCSTATUS_CANCELLED)),
                    1, 0);
            if (!cancelled.isEmpty()) {
                BaobabDocument found = cancelled.getFirst();
                BResourceDefinition linked = registry.getRequired(target.getKey());
                throw new BaobabValidationException(labels.getOrDefault(found.getId(), "A link") + ": " + linked.resourceLabel()
                        + " " + found.getName() + " is cancelled. Choose its amended copy instead.");
            }
        }
    }

    /** The link values in {@code rows} that {@code before} did not hold, by linked final document type. */
    private static void collect(BResourceRegistry registry, BResourceDefinition definition, List<?> rows, List<?> before,
                                Map<String, Set<UUID>> added, Map<UUID, String> labels, boolean top) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.fieldtype() == BFieldType.TABLE && top && field.options() != null) {
                BResourceDefinition child = registry.find(field.options()).orElse(null);
                if (child == null) continue;
                collect(registry, child, cells(rows, field), cells(before, field), added, labels, false);
                continue;
            }
            if (field.fieldtype() != BFieldType.LINK || field.options() == null) continue;
            if (BResourceDefinition.AMENDED_FROM.equals(field.fieldname())) continue;
            BResourceDefinition target = registry.find(field.options()).orElse(null);
            if (target == null || !target.submittable()) continue;
            Set<UUID> had = new HashSet<>();
            for (Object row : before) BaobabUuidUtils.parseUuid(value(row, field)).ifPresent(had::add);
            for (Object row : rows) {
                BaobabUuidUtils.parseUuid(value(row, field)).filter(id -> !had.contains(id)).ifPresent(id -> {
                    added.computeIfAbsent(target.resourceName(), key -> new LinkedHashSet<>()).add(id);
                    labels.putIfAbsent(id, field.label());
                });
            }
        }
    }

    /** Every row of table {@code field} in {@code records}, flattened. */
    private static List<Object> cells(List<?> records, BFieldDefinition field) {
        List<Object> all = new ArrayList<>();
        for (Object record : records) {
            if (value(record, field) instanceof List<?> rows) all.addAll(rows);
        }
        return all;
    }

    private static Object value(Object row, BFieldDefinition field) {
        if (row instanceof BaobabDocument document) return document.fieldValue(field.fieldname());
        if (row instanceof Map<?, ?> map) return map.get(field.fieldname());
        return null;
    }
}

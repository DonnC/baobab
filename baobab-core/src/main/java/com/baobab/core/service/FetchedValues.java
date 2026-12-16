package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FetchFrom;
import com.baobab.core.utils.BaobabUuidUtils;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Copies values from linked records into the fields that fetch from them, when a save points the Link at another
 * record. A value the caller gives is kept, and a record the current user may not read gives nothing.
 */
final class FetchedValues {

    private final DocumentService<?> service;
    private final DocumentValues values;

    FetchedValues(DocumentService<?> service, DocumentValues values) {
        this.service = service;
        this.values = values;
    }

    /** {@code stored} gives the record as it is now, or null for a new one; it is asked only when something fetches. */
    void fill(BResourceDefinition definition, BaobabDocument document, Supplier<? extends BaobabDocument> stored) {
        boolean own = fetches(definition);
        List<BFieldDefinition> tables = definition.fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.TABLE && child(field).filter(FetchedValues::fetches).isPresent()).toList();
        if (!own && tables.isEmpty()) return;
        BaobabDocument before = stored.get();
        Map<String, Map<String, Object>> linked = new HashMap<>();
        if (own) fill(definition, document, before, linked);
        for (BFieldDefinition table : tables) {
            List<?> rowsBefore = before != null && values.read(before, table) instanceof List<?> list ? list : List.of();
            if (!(values.read(document, table) instanceof List<?> rows)) continue;
            for (Object row : rows) {
                if (row instanceof BaobabDocument current) fill(child(table).orElseThrow(), current, same(current, rowsBefore), linked);
            }
        }
    }

    private void fill(BResourceDefinition definition, BaobabDocument document, BaobabDocument before,
            Map<String, Map<String, Object>> linked) {
        for (BFieldDefinition field : definition.fields()) {
            FetchFrom source = FetchFrom.of(field).orElse(null);
            if (source == null || !FetchFrom.copies(field)) continue;
            BFieldDefinition link = definition.fields().stream()
                    .filter(candidate -> candidate.fieldname().equals(source.link()) && candidate.fieldtype() == BFieldType.LINK)
                    .findFirst().orElse(null);
            if (link == null || link.options() == null) continue;
            Object target = values.read(document, link);
            if (equal(target, before == null ? null : values.read(before, link))) continue;
            Object current = values.read(document, field);
            boolean given = !empty(current) && (before == null || !equal(current, values.read(before, field)));
            if (given) continue;
            values.set(document, field, BaobabUuidUtils.parseUuid(target)
                    .map(id -> linked.computeIfAbsent(link.options() + "/" + id, key -> readable(link.options(), id)).get(source.field()))
                    .orElse(null));
        }
    }

    /** The record as the current user sees it: roles, scopes, shares and field policies apply. Empty when out of reach. */
    private Map<String, Object> readable(String type, UUID id) {
        try {
            return service.readableRecords.getObject().of(type).load(List.of(id)).getOrDefault(id, Map.of());
        } catch (BaobabPermissionDeniedException unreadable) {
            return Map.of();
        }
    }

    private Optional<BResourceDefinition> child(BFieldDefinition table) {
        return table.options() == null ? Optional.empty() : service.resourceRegistry.find(table.options());
    }

    private static boolean fetches(BResourceDefinition definition) {
        return definition.fields().stream().anyMatch(field -> FetchFrom.of(field).isPresent());
    }

    private static BaobabDocument same(BaobabDocument row, List<?> rows) {
        return row.getId() == null ? null : rows.stream().filter(BaobabDocument.class::isInstance).map(BaobabDocument.class::cast)
                .filter(candidate -> row.getId().equals(candidate.getId())).findFirst().orElse(null);
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof String text && text.isBlank();
    }

    private static boolean equal(Object left, Object right) {
        if (empty(left) || empty(right)) return empty(left) && empty(right);
        if (left instanceof Number && right instanceof Number) {
            return new BigDecimal(left.toString()).compareTo(new BigDecimal(right.toString())) == 0;
        }
        return Objects.equals(left, right) || left.toString().equals(right.toString());
    }
}

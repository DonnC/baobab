package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** What a new record may take from an existing one. Desk's Duplicate, Copy and paste follow the same rules. */
public final class DocumentCopy {

    private DocumentCopy() {
    }

    /**
     * The record's field values without identity, ownership, {@code no_copy} and unique fields, and secrets.
     * Table rows are copied by the same rules of their own document.
     */
    public static Map<String, Object> values(BResourceRegistry registry, BaobabDocument record) {
        return values(registry, registry.getRequired(record.getResourceType()), (Function<String, Object>) record::fieldValue);
    }

    private static Map<String, Object> values(BResourceRegistry registry, BResourceDefinition definition, Function<String, Object> source) {
        Map<String, Object> copied = new LinkedHashMap<>();
        for (BFieldDefinition field : definition.fields()) {
            if (field.noCopy() || field.unique() || field.fieldtype() == BFieldType.SECRET) {
                continue;
            }
            Object value = source.apply(field.fieldname());
            if (field.fieldtype() == BFieldType.TABLE && value instanceof List<?> rows) {
                value = rows(registry, field, rows);
            }
            if (value != null) {
                copied.put(field.fieldname(), value);
            }
        }
        return copied;
    }

    private static Object rows(BResourceRegistry registry, BFieldDefinition field, List<?> rows) {
        BResourceDefinition child = field.options() == null || field.options().isBlank() ? null : registry.getRequired(field.options());
        return child == null ? rows : rows.stream().filter(Objects::nonNull)
                .map(row -> values(registry, child, row instanceof BaobabDocument document ? (Function<String, Object>) document::fieldValue : (Function<String, Object>) ((Map<?, ?>) row)::get))
                .toList();
    }
}

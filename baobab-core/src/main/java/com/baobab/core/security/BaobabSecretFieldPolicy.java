package com.baobab.core.security;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;

import java.util.List;
import java.util.Map;

/**
 * Built-in rule: a Secret field leaves the server only as {@code {"isSet": true}} or {@code null}, in records,
 * child-table rows, lists and link pickers. Lists therefore never filter or sort by it.
 */
public class BaobabSecretFieldPolicy implements BaobabFieldPolicy {
    public static final Map<String, Object> SET = Map.of("isSet", true);

    private final BResourceRegistry registry;

    public BaobabSecretFieldPolicy(BResourceRegistry registry) {
        this.registry = registry;
    }

    /** Masks by field type, never by record values; Version history already stores these values masked. */
    @Override
    public boolean requiresFullRecord() {
        return false;
    }

    @Override
    public void beforeResponse(String documentType, Map<String, Object> document) {
        registry.find(documentType).ifPresent(definition -> mask(definition, document));
    }

    @SuppressWarnings("unchecked")
    private void mask(BResourceDefinition definition, Map<String, Object> document) {
        for (BFieldDefinition field : definition.fields()) {
            if (!document.containsKey(field.fieldname())) continue;
            if (field.fieldtype() == BFieldType.SECRET) {
                document.put(field.fieldname(), state(document.get(field.fieldname())));
            } else if (field.fieldtype() == BFieldType.TABLE && field.options() != null
                    && document.get(field.fieldname()) instanceof List<?> rows) {
                registry.find(field.options()).ifPresent(child -> rows.forEach(row -> {
                    if (row instanceof Map<?, ?> map) mask(child, (Map<String, Object>) map);
                }));
            }
        }
    }

    public static Object state(Object value) {
        if (value == null || (value instanceof String text && text.isEmpty())) return null;
        return SET;
    }
}

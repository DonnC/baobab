package com.baobab.server.secrets;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabTextUtils;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns what a client sends for a Secret field into what is saved. Clients never see stored values, so they send:
 * a staged token or {@code {"isSet": true, "ref": token}} to replace, {@code {"isSet": true}} to keep, and
 * {@code null}, {@code ""} or {@code {"isSet": false}} to clear. API clients may also send the plain value. An
 * encrypted value from outside is refused: it could only be a copy of another record's secret.
 */
@Component
public class SecretFields {
    private final BResourceRegistry registry;
    private final BaobabSecrets secrets;

    public SecretFields(BResourceRegistry registry, BaobabSecrets secrets) {
        this.registry = registry;
        this.secrets = secrets;
    }

    /** {@code field} or {@code table.column}. */
    public void requireSecret(String documentType, String field) {
        BResourceDefinition definition = registry.find(documentType)
                .orElseThrow(() -> new BaobabValidationException("Unknown document type " + documentType));
        String[] parts = field.split("\\.", 2);
        BFieldDefinition top = field(definition, parts[0]).orElseThrow(() -> new BaobabValidationException(field + " is not a secret field"));
        BFieldDefinition target = parts.length == 1 ? top
                : top.fieldtype() == BFieldType.TABLE && top.options() != null
                ? registry.find(top.options()).flatMap(child -> field(child, parts[1])).orElse(null) : null;
        if (target == null || target.fieldtype() != BFieldType.SECRET) throw new BaobabValidationException(field + " is not a secret field");
    }

    /**
     * Rewrites {@code input} in place. {@code stored} is the record as saved, with encrypted values, or empty for a
     * new record.
     */
    public void resolve(String documentType, Map<String, Object> input, Map<String, Object> stored) {
        BResourceDefinition definition = registry.find(documentType).orElse(null);
        if (definition == null) return;
        for (BFieldDefinition field : definition.fields()) {
            if (!input.containsKey(field.fieldname())) continue;
            if (field.fieldtype() == BFieldType.SECRET) {
                Resolved resolved = resolve(documentType, field.fieldname(), input.get(field.fieldname()));
                if (resolved.keep()) input.remove(field.fieldname());
                else input.put(field.fieldname(), resolved.value());
            } else if (field.fieldtype() == BFieldType.TABLE && field.options() != null) {
                registry.find(field.options()).ifPresent(child -> resolveRows(documentType, field, child, input, stored));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void resolveRows(String documentType, BFieldDefinition table, BResourceDefinition child,
                             Map<String, Object> input, Map<String, Object> stored) {
        List<BFieldDefinition> columns = child.fields().stream().filter(column -> column.fieldtype() == BFieldType.SECRET).toList();
        if (columns.isEmpty() || !(input.get(table.fieldname()) instanceof List<?> rows)) return;
        List<?> previous = stored.get(table.fieldname()) instanceof List<?> list ? list : List.of();
        List<Object> rewritten = new ArrayList<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map)) { rewritten.add(row); continue; }
            Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) map);
            for (BFieldDefinition column : columns) {
                if (!copy.containsKey(column.fieldname())) continue;
                Resolved resolved = resolve(documentType, table.fieldname() + "." + column.fieldname(), copy.get(column.fieldname()));
                copy.put(column.fieldname(), resolved.keep() ? previousValue(previous, copy, column.fieldname()) : resolved.value());
            }
            rewritten.add(copy);
        }
        input.put(table.fieldname(), rewritten);
    }

    private Resolved resolve(String documentType, String field, Object value) {
        if (value == null || (value instanceof String text && text.isEmpty())) return Resolved.clear();
        if (value instanceof Map<?, ?> state) {
            if (!Boolean.TRUE.equals(state.get("isSet"))) return Resolved.clear();
            Object ref = state.get("ref");
            return ref == null ? Resolved.KEEP : Resolved.of(redeem(documentType, field, ref));
        }
        if (value instanceof String text) {
            if (BaobabSecrets.isSealed(text)) throw new BaobabValidationException(field + " cannot take an encrypted value. Type the value instead.");
            return Resolved.of(BaobabSecrets.isStaged(text) ? redeem(documentType, field, text) : text);
        }
        throw new BaobabValidationException(field + " must be text.");
    }

    private String redeem(String documentType, String field, Object ref) {
        if (!(ref instanceof String token) || !BaobabSecrets.isStaged(token)) {
            throw new BaobabValidationException("The value typed for " + field + " could not be used. Type it again.");
        }
        return secrets.redeem(token, TenantContext.requireTenantId(), TenantContext.requireCurrent().userId(), documentType, field);
    }

    private static Object previousValue(List<?> previous, Map<String, Object> row, String column) {
        Object id = row.get("id");
        if (id == null) return null;
        for (Object candidate : previous) {
            if (candidate instanceof BaobabDocument document && Objects.equals(String.valueOf(document.getId()), String.valueOf(id))) {
                var wrapper = PropertyAccessorFactory.forBeanPropertyAccess(document);
                String property = BaobabTextUtils.toCamelCase(column);
                return wrapper.isReadableProperty(property) ? wrapper.getPropertyValue(property) : document.getData().get(column);
            }
            if (candidate instanceof Map<?, ?> map && Objects.equals(String.valueOf(map.get("id")), String.valueOf(id))) {
                return map.get(column);
            }
        }
        return null;
    }

    private static Optional<BFieldDefinition> field(BResourceDefinition definition, String name) {
        return definition.fields().stream().filter(field -> field.fieldname().equals(name)).findFirst();
    }

    private record Resolved(boolean keep, String value) {
        static final Resolved KEEP = new Resolved(true, null);
        static Resolved clear() { return new Resolved(false, null); }
        static Resolved of(String value) { return new Resolved(false, value); }
    }
}

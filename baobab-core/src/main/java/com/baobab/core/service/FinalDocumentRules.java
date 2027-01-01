package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.utils.BaobabConstants;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * The rules every save of a final document follows, whoever saves it (Desk, REST, Java, imports, the assistant): a
 * save never changes a record's status itself, and a submitted or cancelled record does not change. A wrong
 * submitted record is cancelled and amended into a new draft. Only {@link BaobabFinalDocuments} moves a record's status, by saving
 * inside {@link #moving}.
 */
final class FinalDocumentRules {

    /** The status the running submit, cancel or amend is saving, so the save lets it through. */
    static final ScopedValue<Integer> MOVING = ScopedValue.newInstance();

    private FinalDocumentRules() {
    }

    /** Runs {@code save} letting it set the record's status to {@code status}. */
    static <R> R moving(int status, Callable<R> save) throws Exception {
        return ScopedValue.where(MOVING, status).call(save::call);
    }

    /**
     * Before a save of a final document: keeps the stored status and the lifecycle fields, and refuses a change a
     * submitted or cancelled record may not take. {@code stored} is the record before this save, null when new.
     */
    static void check(BResourceRegistry registry, BResourceDefinition definition, BaobabDocument doc, BaobabDocument stored) {
        if (!definition.submittable()) return;
        if (MOVING.isBound()) {
            doc.setDocstatus(MOVING.get());
            return;
        }
        int status = stored == null || stored.getDocstatus() == null ? BaobabConstants.DOCSTATUS_DRAFT : stored.getDocstatus();
        doc.setDocstatus(status);
        keep(doc, stored, BResourceDefinition.AMENDED_FROM);
        keep(doc, stored, BResourceDefinition.CANCEL_REASON);
        if (stored == null || status == BaobabConstants.DOCSTATUS_DRAFT) return;
        List<String> changed = changedFields(registry, definition, doc, stored);
        if (changed.isEmpty()) return;
        if (status == BaobabConstants.DOCSTATUS_CANCELLED) {
            throw new BaobabValidationException(definition.resourceLabel() + " " + stored.getName()
                    + " is cancelled, so it cannot change. Amend it to make a new draft.");
        }
        throw new BaobabValidationException(definition.resourceLabel() + " " + stored.getName() + " is submitted, so "
                + String.join(", ", changed) + " cannot change. Cancel and amend it instead.");
    }

    /** Before a delete: a submitted record is cancelled first. */
    static void checkDelete(BResourceDefinition definition, BaobabDocument stored) {
        if (definition.submittable() && stored != null && stored.isSubmitted()) {
            throw new BaobabValidationException(definition.resourceLabel() + " " + stored.getName()
                    + " is submitted, so it cannot be deleted. Cancel it first.");
        }
    }

    private static void keep(BaobabDocument doc, BaobabDocument stored, String field) {
        Object value = stored == null ? null : stored.fieldValue(field);
        if (!Objects.equals(value, doc.fieldValue(field))) doc.setFieldValue(field, value);
    }

    /** The labels of the fields that differ from the stored record. */
    private static List<String> changedFields(BResourceRegistry registry, BResourceDefinition definition, BaobabDocument doc,
                                              BaobabDocument stored) {
        List<String> changed = new ArrayList<>();
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() == FieldStorage.SYSTEM || field.fieldtype() == BFieldType.SECRET) continue;
            if (BResourceDefinition.AMENDED_FROM.equals(field.fieldname()) || BResourceDefinition.CANCEL_REASON.equals(field.fieldname())) continue;
            if (!same(comparable(registry, field, doc.fieldValue(field.fieldname())),
                    comparable(registry, field, stored.fieldValue(field.fieldname())))) {
                changed.add(field.label());
            }
        }
        return changed;
    }

    /** A value as compared: table rows as their field values only, without ids, names or timestamps. */
    private static Object comparable(BResourceRegistry registry, BFieldDefinition field, Object value) {
        if (field.fieldtype() != BFieldType.TABLE || !(value instanceof List<?> rows)) return value;
        BResourceDefinition child = field.options() == null || field.options().isBlank() ? null : registry.find(field.options()).orElse(null);
        if (child == null) return value;
        List<Map<String, Object>> plain = new ArrayList<>();
        for (Object row : rows) {
            if (row == null) continue;
            Map<String, Object> values = new LinkedHashMap<>();
            for (BFieldDefinition column : child.fields()) {
                if (column.storage() == FieldStorage.SYSTEM || column.fieldtype() == BFieldType.SECRET) continue;
                Object cell = row instanceof BaobabDocument document ? document.fieldValue(column.fieldname())
                        : row instanceof Map<?, ?> map ? map.get(column.fieldname()) : null;
                values.put(column.fieldname(), comparable(registry, column, cell));
            }
            plain.add(values);
        }
        return plain;
    }

    /** Equal values, with numbers compared by amount and empty text the same as no value. */
    private static boolean same(Object left, Object right) {
        left = empty(left) ? null : left;
        right = empty(right) ? null : right;
        if (left instanceof Number || right instanceof Number) {
            BigDecimal a = number(left), b = number(right);
            if (a != null && b != null) return a.compareTo(b) == 0;
        }
        if (left instanceof List<?> a && right instanceof List<?> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (!same(a.get(i), b.get(i))) return false;
            return true;
        }
        if (left instanceof Map<?, ?> a && right instanceof Map<?, ?> b) {
            if (!a.keySet().equals(b.keySet())) return false;
            for (Object key : a.keySet()) if (!same(a.get(key), b.get(key))) return false;
            return true;
        }
        return Objects.equals(left == null ? null : left.toString(), right == null ? null : right.toString());
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof CharSequence text && text.toString().isBlank();
    }

    private static BigDecimal number(Object value) {
        if (value == null) return null;
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException notNumber) {
            return null;
        }
    }
}

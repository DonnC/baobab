package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiExecution;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.server.ai.AiSettingsService;
import com.baobab.server.api.BaobabDocumentResponseFormatter;
import java.util.HashSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Turns records into what the model may see: the same field policies and secret masking as the REST API, minus the
 * fields AI Settings hides, with long values shortened.
 */
@Component
public class AiRecords {
    static final int MAX_VALUE = 2_000;
    private static final Set<String> SYSTEM = Set.of("name", "owner", "created_at", "modified_at", "modified_by", "docstatus", "version");

    private final DocumentService<BaobabDocument> documents;
    private final BaobabDocumentResponseFormatter formatter;
    private final AiSettingsService settings;
    private final BResourceRegistry registry;
    private final BaobabRecordAccess access;

    public AiRecords(DocumentService<BaobabDocument> documents, BaobabDocumentResponseFormatter formatter,
                     AiSettingsService settings, BResourceRegistry registry, BaobabRecordAccess access) {
        this.documents = documents;
        this.formatter = formatter;
        this.settings = settings;
        this.registry = registry;
        this.access = access;
    }

    /** Throws unless the user may read {@code documentType}; returns its definition's own name. */
    public String requireReadable(String documentType) {
        String type = registry.getRequired(documentType).resourceName();
        if (!access.canReach(type, BaobabRecordAccess.READ)) throw new BaobabPermissionDeniedException("Not permitted to read " + type);
        return type;
    }

    /**
     * Throws unless the assistant may change records of {@code documentType}: never framework (core) documents such
     * as users, roles, settings, audit, activity, versions, jobs or logs, only documents that apps define, and only
     * when the user may read them. Returns the definition's own name.
     */
    public String requireWritable(String documentType) {
        String type = requireReadable(documentType);
        BResourceDefinition definition = registry.getRequired(type);
        if (definition.coreDocument() || BaobabConstants.Resources.SERVER_MANAGED.contains(type)) {
            throw BaobabAiExecution.denied("change " + type + " records, which belong to the framework");
        }
        return type;
    }

    public Set<String> hidden(String documentType) {
        Set<String> hidden = new HashSet<>(settings.hiddenFieldsOf(TenantContext.requireTenantId()).getOrDefault(documentType, Set.of()));
        registry.getRequired(documentType).fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.SECRET).map(BFieldDefinition::fieldname).forEach(hidden::add);
        return hidden;
    }

    /** One record as the model sees it. */
    public Map<String, Object> view(String documentType, BaobabDocument document) {
        return view(documentType, documents.toDocumentMap(documentType, document), hidden(documentType));
    }

    Map<String, Object> view(String documentType, Map<String, Object> raw, Set<String> hidden) {
        Map<String, Object> formatted = formatter.format(documentType, new LinkedHashMap<>(raw));
        Map<String, Object> view = new LinkedHashMap<>();
        Map<String, String> tables = new HashMap<>();
        BResourceDefinition definition = registry.find(documentType).orElse(null);
        if (definition != null) {
            for (BFieldDefinition field : definition.fields()) {
                if (field.fieldtype() == BFieldType.TABLE && field.options() != null && !field.options().isBlank()) {
                    tables.put(field.fieldname(), field.options().trim());
                }
            }
        }
        formatted.forEach((key, value) -> {
            if (hidden.contains(key) || key.startsWith("_") || key.equals("id") || key.equals("tenant_id")) return;
            if (value == null || "".equals(value)) return;
            String childType = tables.get(key);
            view.put(key, childType != null && value instanceof List<?> rows ? childRows(childType, rows) : shorten(value));
        });
        return view;
    }

    /** Table rows with the child type's own hidden fields removed, so a hidden column never reaches the model. */
    private Object childRows(String childType, List<?> rows) {
        Set<String> hidden = registry.find(childType).isPresent() ? hidden(childType) : Set.of();
        List<Object> kept = new ArrayList<>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map)) continue;
            Map<String, Object> clean = new LinkedHashMap<>();
            map.forEach((key, value) -> {
                String name = String.valueOf(key);
                // A row keeps its id, so changing it keeps the row and the values the model cannot see in it.
                if (hidden.contains(name) || name.startsWith("_") || name.equals("tenant_id")
                        || name.equals("parent") || name.equals("parent_id")) return;
                if (value == null || "".equals(value)) return;
                clean.put(name, value);
            });
            kept.add(clean);
        }
        return shorten(kept);
    }

    /** Fields the model may filter, set and read for {@code documentType}, by name. */
    public Map<String, BFieldDefinition> fields(String documentType) {
        Set<String> hidden = hidden(documentType);
        Map<String, BFieldDefinition> fields = new LinkedHashMap<>();
        for (BFieldDefinition field : registry.getRequired(documentType).fields()) {
            if (!hidden.contains(field.fieldname())) fields.put(field.fieldname(), field);
        }
        return fields;
    }

    /**
     * Refuses values for system, hidden or unknown fields, so a write cannot reach what the model cannot see or what
     * the framework owns (owner, docstatus, timestamps, version).
     */
    public Map<String, Object> writable(String documentType, Map<String, Object> values) {
        Map<String, BFieldDefinition> fields = fields(documentType);
        Map<String, Object> accepted = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (SYSTEM.contains(key) && !key.equals("name") || key.equals("id") || key.equals("tenant_id") || key.startsWith("_")) {
                throw BaobabAiExecution.denied("set the system field " + key);
            }
            if (!fields.containsKey(key) && !key.equals("name")) {
                throw new BaobabValidationException(documentType + " has no field the assistant may set named " + key + ".");
            }
            // Rows follow the same rule as the record: a cell the model cannot see, it cannot set.
            BFieldDefinition field = fields.get(key);
            if (field != null && field.fieldtype() == BFieldType.TABLE && field.options() != null && !field.options().isBlank()
                    && registry.find(field.options().trim()).isPresent() && value instanceof Collection<?> rows) {
                Set<String> hidden = hidden(field.options().trim());
                Set<String> innerTables = fields(field.options().trim()).values().stream()
                        .filter(column -> column.fieldtype() == BFieldType.TABLE).map(BFieldDefinition::fieldname)
                        .collect(Collectors.toSet());
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> cells) for (Object cell : cells.keySet()) {
                        if (hidden.contains(String.valueOf(cell))) throw BaobabAiExecution.denied("set the hidden field " + key + "." + cell);
                        // Refused before a card is shown: rows inside table rows would not be kept.
                        if (innerTables.contains(String.valueOf(cell)) && hasValue(cells.get(cell)))
                            throw new BaobabValidationException("Rows of " + field.label() + " cannot hold rows in "
                                    + cell + ": a table inside table rows is not supported yet.");
                    }
                }
            }
            accepted.put(key, value);
        });
        return accepted;
    }

    /**
     * Puts back, in rows the model kept (same id), the cells it was never shown: fields AI Settings hides and Secret
     * columns. Values a field policy hides are put back by the document writer the same way. Rows without an id are new.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> keepHiddenRowValues(String documentType, Map<String, Object> values, BaobabDocument stored) {
        Map<String, Object> current = documents.toDocumentMap(documentType, stored);
        Map<String, BFieldDefinition> fields = new LinkedHashMap<>();
        registry.find(documentType).ifPresent(definition -> definition.fields().forEach(field -> fields.put(field.fieldname(), field)));
        values.forEach((key, value) -> {
            BFieldDefinition field = fields.get(key);
            if (field == null || field.fieldtype() != BFieldType.TABLE || field.options() == null || field.options().isBlank()
                    || !(current.get(key) instanceof List<?> storedRows)) return;
            // Clearing a table (null) removes every row, so it is checked like an empty list.
            List<?> incoming = value == null ? List.of() : value instanceof List<?> list ? list : null;
            if (incoming == null) return;
            String childType = field.options().trim();
            Set<String> hidden = registry.find(childType).isPresent() ? hidden(childType) : Set.of();
            if (hidden.isEmpty()) return;
            // A set Secret is known to be there; only values the assistant was not shown at all block removing a row.
            Set<String> blocking = new HashSet<>(hidden);
            fields(childType).values().forEach(column -> { if (column.fieldtype() == BFieldType.SECRET) blocking.remove(column.fieldname()); });
            Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
            storedRows.forEach(row -> { if (row instanceof Map<?, ?> cells && cells.get("id") != null) byId.put(String.valueOf(cells.get("id")), (Map<String, Object>) cells); });
            Set<String> sent = new HashSet<>();
            for (Object row : incoming) {
                if (!(row instanceof Map<?, ?> cells) || cells.get("id") == null) continue;
                sent.add(String.valueOf(cells.get("id")));
                Map<String, Object> original = byId.get(String.valueOf(cells.get("id")));
                if (original == null) continue;
                hidden.forEach(cell -> { if (original.containsKey(cell)) ((Map<String, Object>) cells).put(cell, original.get(cell)); });
            }
            // A row left out is removed. One that holds values hidden from the assistant cannot be removed by it, since
            // that would erase what it was never shown (this is also what happens when rows are sent without their ids).
            byId.forEach((id, original) -> {
                if (!sent.contains(id) && blocking.stream().anyMatch(cell -> hasValue(original.get(cell))))
                    throw new BaobabValidationException("A row of " + field.label()
                            + " holds values hidden from the assistant, so it cannot remove or replace it. Keep each row's id, or change this table in Desk.");
            });
        });
        return values;
    }

    static boolean hasValue(Object value) {
        if (value == null || Boolean.FALSE.equals(value)) return false;
        if (value instanceof Number number) return number.doubleValue() != 0;
        if (value instanceof String text) return !text.isBlank();
        if (value instanceof Collection<?> list) return !list.isEmpty();
        if (value instanceof Map<?, ?> map) return !map.isEmpty();
        return true;
    }

    private static Object shorten(Object value) {
        if (value instanceof String text && text.length() > MAX_VALUE) return text.substring(0, MAX_VALUE) + "… (shortened)";
        if (value instanceof Collection<?> list && list.size() > 50) return new ArrayList<>(list).subList(0, 50);
        return value;
    }
}

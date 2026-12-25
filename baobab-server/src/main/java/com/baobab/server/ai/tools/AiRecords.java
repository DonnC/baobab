package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiExecution;
import com.baobab.core.document.BaobabDocument;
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
                if (hidden.contains(name) || name.startsWith("_") || name.equals("id") || name.equals("tenant_id")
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
                throw new com.baobab.core.exception.BaobabValidationException(documentType + " has no field the assistant may set named " + key + ".");
            }
            // Writing a table replaces all its rows. The model never sees a row's hidden or secret values, so it cannot
            // send them back, and a rewrite would silently erase them: such tables are changed in Desk, not here.
            BFieldDefinition field = fields.get(key);
            if (field != null && field.fieldtype() == BFieldType.TABLE && field.options() != null && !field.options().isBlank()
                    && registry.find(field.options().trim()).isPresent() && !hidden(field.options().trim()).isEmpty()) {
                throw BaobabAiExecution.denied("rewrite " + (field.label() == null ? key : field.label())
                        + ", whose rows have fields hidden from the assistant; change it in Desk instead");
            }
            accepted.put(key, value);
        });
        return accepted;
    }

    private static Object shorten(Object value) {
        if (value instanceof String text && text.length() > MAX_VALUE) return text.substring(0, MAX_VALUE) + "… (shortened)";
        if (value instanceof Collection<?> list && list.size() > 50) return new ArrayList<>(list).subList(0, 50);
        return value;
    }
}

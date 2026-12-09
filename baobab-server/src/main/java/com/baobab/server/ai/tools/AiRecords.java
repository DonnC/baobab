package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiExecution;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabSecurityService;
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
    private final BaobabSecurityService security;

    public AiRecords(DocumentService<BaobabDocument> documents, BaobabDocumentResponseFormatter formatter,
                     AiSettingsService settings, BResourceRegistry registry, BaobabSecurityService security) {
        this.documents = documents;
        this.formatter = formatter;
        this.settings = settings;
        this.registry = registry;
        this.security = security;
    }

    /** Throws unless the user may read {@code documentType}; returns its definition's own name. */
    public String requireReadable(String documentType) {
        String type = registry.getRequired(documentType).resourceName();
        if (!security.hasDocumentReadAccess(type)) throw new BaobabPermissionDeniedException("Not permitted to read " + type);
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
        formatted.forEach((key, value) -> {
            if (hidden.contains(key) || key.startsWith("_") || key.equals("id") || key.equals("tenant_id")) return;
            if (value == null || "".equals(value)) return;
            view.put(key, shorten(value));
        });
        return view;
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

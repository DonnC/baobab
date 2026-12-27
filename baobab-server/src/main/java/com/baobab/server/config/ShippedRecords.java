package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabJsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Adds records that Baobab and apps ship as files (print layouts, reports) to each workspace, keyed by a key field, and
 * updates copies nobody edited. A copy edited in Desk is kept and the newer shipped one is logged. Settings people make
 * on a copy ({@code keep}, such as whether it is turned on) are never overwritten.
 */
@Slf4j
@Component
public class ShippedRecords {
    static final String FINGERPRINT = "shipped_fingerprint";

    /** One kind of shipped record. {@code json} lists fields a file may write as JSON that the record keeps as text. */
    public record Kind(String documentType, String keyField, String label, List<String> shippedFields, List<String> json,
            Map<String, Object> defaults, List<String> keep) {
    }

    private final DocumentService<BaobabDocument> documents;
    private final ObjectMapper objectMapper;

    public ShippedRecords(DocumentService<BaobabDocument> documents, ObjectMapper objectMapper) {
        this.documents = documents;
        this.objectMapper = objectMapper;
    }

    /** Reads every classpath file matching {@code pattern}, then the installed apps' {@code extra}, keyed by the key field. */
    public Map<String, JsonNode> read(Kind kind, String pattern, List<JsonNode> extra) {
        Map<String, JsonNode> shipped = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(pattern)) {
                JsonNode record = objectMapper.readTree(resource.getInputStream());
                shipped.put(record.path(kind.keyField()).asString(""), record);
            }
        } catch (Exception unreadable) {
            log.warn("Shipped {}s could not be read: {}", kind.label(), unreadable.getMessage());
        }
        for (JsonNode record : extra) shipped.put(record.path(kind.keyField()).asString(""), record);
        shipped.remove("");
        return shipped;
    }

    /** Adds or updates each shipped record in every workspace Baobab seeds. */
    public void seed(Kind kind, Map<String, JsonNode> shipped) {
        if (shipped.isEmpty()) return;
        for (String tenant : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            TenantContext.runAs(new TenantExecution(tenant, BaobabSecurityService.ADMIN_EMAIL,
                    Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> shipped.values().forEach(record -> upsert(kind, record, tenant)));
        }
    }

    @SuppressWarnings("unchecked")
    private void upsert(Kind kind, JsonNode seed, String tenant) {
        String key = seed.path(kind.keyField()).asString("");
        String type = kind.documentType();
        try {
            Map<String, Object> payload = new LinkedHashMap<>(objectMapper.convertValue(seed, Map.class));
            for (String field : kind.json()) {
                if (payload.get(field) instanceof Map<?, ?> || payload.get(field) instanceof List<?>) {
                    payload.put(field, BaobabJsonUtils.toJson(payload.get(field)));
                }
            }
            String fingerprint = fingerprint(kind, payload);
            payload.put(FINGERPRINT, fingerprint);
            kind.defaults().forEach(payload::putIfAbsent);
            Optional<BaobabDocument> existing = documents.getList(type,
                    List.of(new FilterCriterion(kind.keyField(), SqlFilterOperator.EQ, key)), 1, 0).stream().findFirst();
            if (existing.isEmpty()) {
                GenericDocument record = new GenericDocument();
                record.setResourceType(type);
                documents.hydrateDocument(type, record, payload);
                documents.insert(type, record);
                return;
            }
            BaobabDocument record = documents.getDocument(type, existing.get().getName()).orElse(existing.get());
            Object last = record.fieldValue(FINGERPRINT);
            if (fingerprint.equals(last)) return;
            Map<String, Object> current = documents.toDocumentMap(type, record);
            if (last != null && !fingerprint(kind, current).equals(last)) {
                log.info("A newer {} {} ships, but workspace {} edited its copy; the edited one is kept", kind.label(), key, tenant);
                return;
            }
            kind.keep().forEach(payload::remove);
            documents.hydrateDocument(type, record, payload);
            documents.save(record);
        } catch (RuntimeException failed) {
            log.warn("{} {} could not be added for workspace {}: {}", kind.label(), key, tenant, failed.getMessage());
        }
    }

    private static String fingerprint(Kind kind, Map<String, Object> record) {
        StringBuilder content = new StringBuilder();
        for (String field : kind.shippedFields()) {
            Object value = record.get(field);
            content.append(field).append('=').append(value == null ? "" : value.toString().replace("\r\n", "\n")).append('\u0000');
        }
        return AppClientScriptBootstrapper.fingerprint(content.toString());
    }
}

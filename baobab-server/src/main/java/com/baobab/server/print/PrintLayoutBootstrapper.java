package com.baobab.server.print;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.config.AppClientScriptBootstrapper;
import com.baobab.server.config.WorkspaceAppResourceLoader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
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
 * Adds the print layouts apps ship ({@code baobab/print-layouts/*.printlayout.json}, keyed by {@code layout_key}) and
 * updates copies nobody edited, as shipped web pages are. A copy edited in Desk is kept and the newer one logged.
 */
@Slf4j
@Component
public class PrintLayoutBootstrapper implements ApplicationRunner {

    private static final String PATTERN = "classpath*:/baobab/print-layouts/*.printlayout.json";
    private static final List<String> SHIPPED_FIELDS = List.of("title", "document_type", "paper", "orientation", "margin_mm",
            "header", "body", "footer", "styles", "design");
    private static final String FINGERPRINT = "shipped_fingerprint";

    private final DocumentService<BaobabDocument> documents;
    private final ObjectMapper objectMapper;
    private final WorkspaceAppResourceLoader appResources;

    public PrintLayoutBootstrapper(DocumentService<BaobabDocument> documents, ObjectMapper objectMapper,
            WorkspaceAppResourceLoader appResources) {
        this.documents = documents;
        this.objectMapper = objectMapper;
        this.appResources = appResources;
    }

    @Override
    public void run(ApplicationArguments args) {
        Map<String, JsonNode> shipped = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources(PATTERN)) {
                JsonNode layout = objectMapper.readTree(resource.getInputStream());
                shipped.put(layout.path("layout_key").asString(""), layout);
            }
        } catch (Exception unreadable) {
            log.warn("Shipped print layouts could not be read: {}", unreadable.getMessage());
        }
        for (JsonNode layout : appResources.loadInstalledAppPrintLayouts()) shipped.put(layout.path("layout_key").asString(""), layout);
        shipped.remove("");
        if (shipped.isEmpty()) return;
        for (String tenant : BaobabSecurityService.COMPATIBILITY_SEED_TENANTS) {
            TenantContext.runAs(new TenantExecution(tenant, BaobabSecurityService.ADMIN_EMAIL,
                    Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> shipped.values().forEach(layout -> upsert(layout, tenant)));
        }
    }

    @SuppressWarnings("unchecked")
    private void upsert(JsonNode seed, String tenant) {
        String key = seed.path("layout_key").asString("");
        try {
            Map<String, Object> payload = new LinkedHashMap<>(objectMapper.convertValue(seed, Map.class));
            // A shipped design may be written as JSON in the file; the record keeps it as text.
            if (payload.get("design") instanceof Map<?, ?> || payload.get("design") instanceof List<?>) {
                payload.put("design", com.baobab.core.utils.BaobabJsonUtils.toJson(payload.get("design")));
            }
            String fingerprint = fingerprint(payload);
            payload.put(FINGERPRINT, fingerprint);
            payload.putIfAbsent("enabled", true);
            Optional<BaobabDocument> existing = documents.getList(BaobabConstants.Resources.PRINT_LAYOUT,
                    List.of(new FilterCriterion("layout_key", SqlFilterOperator.EQ, key)), 1, 0).stream().findFirst();
            if (existing.isEmpty()) {
                GenericDocument layout = new GenericDocument();
                layout.setResourceType(BaobabConstants.Resources.PRINT_LAYOUT);
                documents.hydrateDocument(BaobabConstants.Resources.PRINT_LAYOUT, layout, payload);
                documents.insert(BaobabConstants.Resources.PRINT_LAYOUT, layout);
                return;
            }
            BaobabDocument layout = documents.getDocument(BaobabConstants.Resources.PRINT_LAYOUT, existing.get().getName()).orElse(existing.get());
            Object last = layout.fieldValue(FINGERPRINT);
            if (fingerprint.equals(last)) return;
            Map<String, Object> current = documents.toDocumentMap(BaobabConstants.Resources.PRINT_LAYOUT, layout);
            if (last != null && !fingerprint(current).equals(last)) {
                log.info("A newer print layout {} ships, but workspace {} edited its copy; the edited one is kept", key, tenant);
                return;
            }
            payload.remove("is_default");
            payload.remove("enabled");
            documents.hydrateDocument(BaobabConstants.Resources.PRINT_LAYOUT, layout, payload);
            documents.save(layout);
        } catch (RuntimeException failed) {
            log.warn("Print layout {} could not be added for workspace {}: {}", key, tenant, failed.getMessage());
        }
    }

    private static String fingerprint(Map<String, Object> layout) {
        StringBuilder content = new StringBuilder();
        for (String field : SHIPPED_FIELDS) {
            Object value = layout.get(field);
            content.append(field).append('=').append(value == null ? "" : value.toString().replace("\r\n", "\n")).append('\u0000');
        }
        return AppClientScriptBootstrapper.fingerprint(content.toString());
    }
}

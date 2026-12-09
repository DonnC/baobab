package com.baobab.server.api;

import com.baobab.core.utils.BaobabConstants;

import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabRecordScopes;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.DocumentService;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import com.baobab.server.authoring.BaobabDocumentAuthoringRequest;
import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.authoring.BaobabDocumentRuntimeService;
import com.baobab.server.authoring.BaobabDocumentRuntimeDescriptor;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.cache.CacheScope;
import java.time.Duration;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/core/document")
public class BaobabMetadataController {

    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;
    private final BaobabSecurityService securityService;
    private final DocumentService<BaobabDocument> documentService;
    private final BaobabDocumentAuthoringService authoringService;
    private final BaobabClientScriptService clientScriptService;
    private final BaobabDocumentRuntimeService documentRuntimeService;
    private final BaobabRuntimeModeGuard runtimeModeGuard;
    private final BaobabCacheManager cacheManager;
    private final BaobabFieldPolicies fieldPolicies;
    private final BaobabRecordScopes recordScopes;

    public BaobabMetadataController(
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry,
            BaobabSecurityService securityService,
            DocumentService<BaobabDocument> documentService,
            BaobabDocumentAuthoringService authoringService,
            BaobabClientScriptService clientScriptService,
            BaobabDocumentRuntimeService documentRuntimeService,
            BaobabRuntimeModeGuard runtimeModeGuard,
            BaobabCacheManager cacheManager,
            BaobabFieldPolicies fieldPolicies,
            BaobabRecordScopes recordScopes) {
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
        this.securityService = securityService;
        this.documentService = documentService;
        this.authoringService = authoringService;
        this.clientScriptService = clientScriptService;
        this.documentRuntimeService = documentRuntimeService;
        this.runtimeModeGuard = runtimeModeGuard;
        this.cacheManager = cacheManager;
        this.fieldPolicies = fieldPolicies;
        this.recordScopes = recordScopes;
    }

    @GetMapping("/{documentType}/schema")
    @PreAuthorize("hasPermission(#documentType, 'SCHEMA')")
    public ResponseEntity<BResourceDefinition> getSchema(@PathVariable String documentType) {
        BaobabCacheRegion cache = cacheManager.region(BaobabConstants.CacheRegions.METADATA_SCHEMA, CacheScope.GLOBAL);
        Object cached = cache.get(documentType).orElse(null);
        if (cached != null) {
            return ResponseEntity.ok((BResourceDefinition) cached);
        }

        return resourceRegistry.find(documentType)
                .map(schema -> {
                    cache.put(documentType, schema, Duration.ofMinutes(10));
                    return ResponseEntity.ok(schema);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{documentType}/options")
    public ResponseEntity<BaobabOptionsResponse> getOptions(
            @PathVariable String documentType,
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "limit", defaultValue = "20") int limit) {
        String normalizedType = documentType.trim();
        int pageSize = Math.max(1, Math.min(limit, 100));

        if ("Document".equalsIgnoreCase(normalizedType)) {
            List<BaobabOptionItemResponse> items = resourceRegistry.listAll().stream()
                    .sorted(Comparator.comparing(BResourceDefinition::resourceLabel, String.CASE_INSENSITIVE_ORDER))
                    .map(definition -> new BaobabOptionItemResponse(
                            definition.resourceName(),
                            definition.resourceLabel(),
                            definition.module()))
                    .filter(item -> matchesQuery(query, item.id(), item.title(), item.description()))
                    .limit(pageSize)
                    .toList();
            return ResponseEntity.ok(new BaobabOptionsResponse(items));
        }

        if ("Module".equalsIgnoreCase(normalizedType)) {
            Map<String, BaobabOptionItemResponse> itemsById = new LinkedHashMap<>();
            resourceRegistry.listAll().stream()
                    .map(BResourceDefinition::module)
                    .filter(module -> module != null && !module.isBlank())
                    .forEach(module -> itemsById.putIfAbsent(
                            module,
                            new BaobabOptionItemResponse(module, humanizeModule(module), module)));
            appRegistry.listAll().forEach(manifest -> itemsById.put(
                    manifest.appId(),
                    new BaobabOptionItemResponse(manifest.appId(), manifest.appLabel(), manifest.appName())));

            List<BaobabOptionItemResponse> items = itemsById.values().stream()
                    .sorted(Comparator.comparing(BaobabOptionItemResponse::title, String.CASE_INSENSITIVE_ORDER))
                    .filter(item -> matchesQuery(query, item.id(), item.title(), item.description()))
                    .limit(pageSize)
                    .toList();
            return ResponseEntity.ok(new BaobabOptionsResponse(items));
        }

        if (!securityService.hasDocumentReadAccess(normalizedType)) {
            return ResponseEntity.status(403).build();
        }

        BResourceDefinition definition = resourceRegistry.find(normalizedType).orElse(null);
        if (definition == null) {
            return ResponseEntity.notFound().build();
        }

        List<BaobabOptionItemResponse> items = documentService.getList(normalizedType, recordScopes.conditions(normalizedType), pageSize, 0).stream()
                .map(document -> fieldPolicies.beforeResponse(normalizedType,
                        new java.util.LinkedHashMap<>(documentService.toDocumentMap(normalizedType, document))))
                .map(payload -> new BaobabOptionItemResponse(
                        valueAsString(payload, "name"),
                        resolveDocumentTitle(definition, payload),
                        resolveDocumentDescription(payload)))
                .filter(item -> item.id() != null && !item.id().isBlank())
                .filter(item -> matchesQuery(query, item.id(), item.title(), item.description()))
                .toList();
        return ResponseEntity.ok(new BaobabOptionsResponse(items));
    }

    @PutMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabDocumentAuthoringRecord> saveAuthoring(
            @PathVariable String documentType,
            @RequestBody BaobabDocumentAuthoringRequest request) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        requireAuthoringEditable(documentType);
        BaobabDocumentAuthoringRecord record = authoringService.save(documentType, request);
        if (record.clientScript() != null) {
            clientScriptService.save(documentType, record.clientScript());
        }

        cacheManager.region(BaobabConstants.CacheRegions.METADATA_SCHEMA, CacheScope.GLOBAL).evict(documentType);
        cacheManager.region(BaobabConstants.CacheRegions.METADATA_AUTHORING, CacheScope.GLOBAL).evict(documentType);
        cacheManager.region(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME, CacheScope.TENANT).evictEverywhere(documentType);

        return ResponseEntity.ok(record);
    }

    @GetMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabDocumentAuthoringRecord> getAuthoring(@PathVariable String documentType) {
        BaobabCacheRegion cache = cacheManager.region(BaobabConstants.CacheRegions.METADATA_AUTHORING, CacheScope.GLOBAL);
        Object cached = cache.get(documentType).orElse(null);
        if (cached != null) {
            return ResponseEntity.ok((BaobabDocumentAuthoringRecord) cached);
        }

        return authoringService.find(documentType)
                .map(record -> {
                    cache.put(documentType, record, Duration.ofMinutes(10));
                    return ResponseEntity.ok(record);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<Void> deleteAuthoring(@PathVariable String documentType) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        authoringService.delete(documentType);
        cacheManager.region(BaobabConstants.CacheRegions.METADATA_SCHEMA, CacheScope.GLOBAL).evict(documentType);
        cacheManager.region(BaobabConstants.CacheRegions.METADATA_AUTHORING, CacheScope.GLOBAL).evict(documentType);
        cacheManager.region(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME, CacheScope.TENANT).evictEverywhere(documentType);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{documentType}/client-script")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabClientScriptDefinition> getClientScript(@PathVariable String documentType) {
        return clientScriptService.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/{documentType}/client-script")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabClientScriptDefinition> saveClientScript(
            @PathVariable String documentType,
            @RequestBody BaobabClientScriptDefinition definition) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        requireAuthoringEditable(documentType);

        cacheManager.region(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME, CacheScope.TENANT).evictEverywhere(documentType);

        return ResponseEntity.ok(clientScriptService.save(documentType, definition));
    }

    /**
     * Every document's own actions (approve, dispatch...), by document, for granting them to roles.
     * Documents without any are left out.
     */
    @GetMapping("/actions")
    @PreAuthorize("hasPermission('RolePermission', 'READ')")
    public ResponseEntity<Map<String, List<String>>> getAllActions() {
        Map<String, List<String>> byDocument = new java.util.TreeMap<>();
        for (BResourceDefinition definition : resourceRegistry.listAll()) {
            List<String> custom = List.copyOf(documentService.declaredActions(definition.resourceName()));
            if (!custom.isEmpty()) {
                byDocument.put(definition.resourceName(), custom);
            }
        }
        return ResponseEntity.ok(byDocument);
    }

    /**
     * The document's actions: each method callers may run, the permission it needs, and whether the current
     * user holds it. Desk uses it for action buttons and for granting a document's own actions to roles.
     */
    @GetMapping("/{documentType}/actions")
    @PreAuthorize("hasPermission(#documentType, 'SCHEMA')")
    public ResponseEntity<List<Map<String, Object>>> getActions(@PathVariable String documentType) {
        if (resourceRegistry.find(documentType).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        List<Map<String, Object>> actions = new java.util.ArrayList<>();
        documentService.declaredMethods(documentType).forEach((method, permission) -> {
            Map<String, Object> action = new java.util.LinkedHashMap<>();
            action.put("method", method);
            action.put("permission", permission);
            action.put("custom", !DocumentService.isStandardPermission(permission));
            action.put("allowed", securityService.hasDocumentPermission(documentType, permission));
            actions.add(action);
        });
        return ResponseEntity.ok(actions);
    }

    @GetMapping("/{documentType}/form-runtime")
    @PreAuthorize("hasPermission(#documentType, 'SCHEMA')")
    public ResponseEntity<BaobabDocumentRuntimeDescriptor> getFormRuntime(@PathVariable String documentType) {
        BaobabCacheRegion cache = cacheManager.region(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME, CacheScope.TENANT);
        Object cached = cache.get(documentType).orElse(null);
        if (cached != null) {
            return ResponseEntity.ok((BaobabDocumentRuntimeDescriptor) cached);
        }

        return resourceRegistry.find(documentType)
                .map(ignored -> {
                    BaobabDocumentRuntimeDescriptor descriptor = documentRuntimeService.runtimeDescriptor(documentType);
                    cache.put(documentType, descriptor, Duration.ofMinutes(10));
                    return ResponseEntity.ok(descriptor);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private void requireAuthoringEditable(String documentType) {
        resourceRegistry.find(documentType)
                .filter(BResourceDefinition::coreDocument)
                .ifPresent(definition -> {
                    runtimeModeGuard.requireCoreDocumentAuthoringAllowed();
                });
    }

    private boolean matchesQuery(String query, String... values) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        for (String value : values) {
            if (value != null && value.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String resolveDocumentTitle(BResourceDefinition definition, Map<String, Object> payload) {
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        if (autoname.startsWith("field:")) {
            String fieldname = autoname.substring("field:".length()).trim();
            String value = valueAsString(payload, fieldname);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }

        for (BFieldDefinition field : definition.fields()) {
            if (field.label() == null) {
                continue;
            }
            String normalizedFieldtype = field.fieldtype() == null ? "" : field.fieldtype().toValue();
            if (!normalizedFieldtype.equals("data") && !normalizedFieldtype.equals("text")) {
                continue;
            }
            String label = field.label().trim().toLowerCase(Locale.ROOT);
            if (!List.of("title", "name", "subject", "label", "description").contains(label)) {
                continue;
            }
            String value = valueAsString(payload, field.fieldname());
            if (value != null && !value.isBlank()) {
                return value;
            }
        }

        return valueAsString(payload, "name");
    }

    private String resolveDocumentDescription(Map<String, Object> payload) {
        for (String key : List.of("description", "module", "status", "email", "subject")) {
            String value = valueAsString(payload, key);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private String valueAsString(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : value.toString();
    }

    private String humanizeModule(String module) {
        if (module == null || module.isBlank()) {
            return "";
        }
        String normalized = module.replace('-', ' ').replace('_', ' ').trim();
        String[] parts = normalized.split("\\s+");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(' ');
            }
            builder.append(part.substring(0, 1).toUpperCase(Locale.ROOT));
            if (part.length() > 1) {
                builder.append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return builder.toString();
    }

    public record BaobabOptionItemResponse(String id, String title, String description) {
    }

    public record BaobabOptionsResponse(List<BaobabOptionItemResponse> items) {
    }
}

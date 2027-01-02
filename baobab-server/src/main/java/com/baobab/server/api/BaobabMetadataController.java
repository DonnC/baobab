package com.baobab.server.api;

import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.utils.BaobabConstants;

import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.core.service.DocumentService;
import com.baobab.server.audit.DesignChanges;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import com.baobab.server.authoring.BaobabDocumentAuthoringRequest;
import com.baobab.server.authoring.BaobabDocumentAuthoringRecord;
import com.baobab.server.authoring.BaobabDocumentAuthoringService;
import com.baobab.server.authoring.BaobabDocumentRuntimeService;
import com.baobab.server.authoring.BaobabDocumentRuntimeDescriptor;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import com.baobab.server.workflow.WorkflowForm;
import java.util.ArrayList;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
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

import com.baobab.core.cache.BaobabCaches;

import java.util.Comparator;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/core/document")
public class BaobabMetadataController {
    private static final int MAX_TITLES = 100;


    private final BResourceRegistry resourceRegistry;
    private final BaobabAppRegistry appRegistry;
    private final BaobabSecurityService securityService;
    private final DocumentService<BaobabDocument> documentService;
    private final BaobabDocumentAuthoringService authoringService;
    private final BaobabClientScriptService clientScriptService;
    private final BaobabDocumentRuntimeService documentRuntimeService;
    private final BaobabRuntimeModeGuard runtimeModeGuard;
    private final BaobabCaches caches;
    private final BaobabFieldPolicies fieldPolicies;
    private final AuthorizedDocumentWriter writer;
    private final BaobabReadableRecords readableRecords;
    private final BaobabListFilters listFilters;
    private WorkflowForm workflowForm;

    /** The workflow owns its Approval section: the builder shows it locked, and a save leaves it out. */
    @Autowired(required = false)
    void setWorkflowForm(WorkflowForm workflowForm) {
        this.workflowForm = workflowForm;
    }

    private BaobabDocumentAuthoringRequest withoutWorkflowParts(String documentType, BaobabDocumentAuthoringRequest request) {
        if (workflowForm == null || request == null) return request;
        return new BaobabDocumentAuthoringRequest(workflowForm.strip(documentType, request.vantSchema()),
                workflowForm.strip(documentType, request.extractedSchema()), request.clientScript());
    }

    private BaobabDocumentAuthoringRecord withWorkflowParts(BaobabDocumentAuthoringRecord record) {
        if (workflowForm == null || record == null) return record;
        return new BaobabDocumentAuthoringRecord(record.documentType(), workflowForm.presentToBuilder(record.documentType(), record.vantSchema()),
                record.extractedSchema(), record.clientScript());
    }

    public BaobabMetadataController(
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry,
            BaobabSecurityService securityService,
            DocumentService<BaobabDocument> documentService,
            BaobabDocumentAuthoringService authoringService,
            BaobabClientScriptService clientScriptService,
            BaobabDocumentRuntimeService documentRuntimeService,
            BaobabRuntimeModeGuard runtimeModeGuard,
            BaobabCaches caches,
            BaobabFieldPolicies fieldPolicies,
            AuthorizedDocumentWriter writer,
            BaobabReadableRecords readableRecords,
            BaobabListFilters listFilters) {
        this.resourceRegistry = resourceRegistry;
        this.appRegistry = appRegistry;
        this.securityService = securityService;
        this.documentService = documentService;
        this.authoringService = authoringService;
        this.clientScriptService = clientScriptService;
        this.documentRuntimeService = documentRuntimeService;
        this.runtimeModeGuard = runtimeModeGuard;
        this.caches = caches;
        this.fieldPolicies = fieldPolicies;
        this.writer = writer;
        this.readableRecords = readableRecords;
        this.listFilters = listFilters;
    }

    /** Every document type the caller may see, or one app's, as a summary without fields: for menus, home pages and pickers. */
    @GetMapping
    public List<BaobabDocumentSummary> summaries(@RequestParam(required = false) String module) {
        List<BaobabDocumentSummary> all = BaobabDocumentSummary.of(resourceRegistry.listAll(), Set.copyOf(securityService.visibleDocuments()),
                type -> workflowForm != null && workflowForm.governs(type));
        return module == null || module.isBlank() ? all : all.stream().filter(summary -> summary.module().equals(module.trim())).toList();
    }

    @GetMapping("/{documentType}/schema")
    @PreAuthorize("hasPermission(#documentType, 'SCHEMA')")
    public ResponseEntity<BResourceDefinition> getSchema(@PathVariable String documentType) {
        Cache cache = caches.shared(BaobabConstants.CacheRegions.METADATA_SCHEMA);
        BResourceDefinition cached = cache.get(documentType, BResourceDefinition.class);
        if (cached != null) {
            return ResponseEntity.ok(cached);
        }

        return resourceRegistry.find(documentType)
                .map(schema -> {
                    cache.put(documentType, schema);
                    return ResponseEntity.ok(schema);
                })
                .orElseThrow(() -> new BaobabNotFoundException("Document type", documentType));
    }

    /**
     * The titles of up to {@value #MAX_TITLES} records by id, for showing links. Only records within the caller's reach
     * are named, with field rules applied; others, and values that are not ids, are left out.
     */
    @GetMapping("/{documentType}/titles")
    public Map<String, String> titles(@PathVariable String documentType, @RequestParam List<String> ids) {
        if (ids.size() > MAX_TITLES) {
            throw new BaobabValidationException("Ask for at most " + MAX_TITLES + " titles at a time.");
        }
        BResourceDefinition definition = resourceRegistry.find(documentType)
                .orElseThrow(() -> new BaobabNotFoundException("Document type", documentType));
        List<UUID> found = ids.stream().map(BaobabUuidUtils::parseUuid).flatMap(Optional::stream).distinct().toList();
        Map<String, String> titles = new LinkedHashMap<>();
        if (!found.isEmpty()) {
            readableRecords.of(documentType).load(found)
                    .forEach((id, payload) -> titles.put(id.toString(), RecordTitle.of(definition, payload)));
        }
        return titles;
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

        if (!writer.canRead(normalizedType)) {
            throw new BaobabPermissionDeniedException("Not permitted to read " + normalizedType);
        }

        BResourceDefinition definition = resourceRegistry.find(normalizedType).orElse(null);
        if (definition == null) {
            throw new BaobabNotFoundException("Document type", normalizedType);
        }

        boolean users = BaobabConstants.Resources.USER.equals(definition.resourceName());
        // The database searches before the page limit, so a match past the first page is still offered.
        List<FilterCriterion> criteria = new ArrayList<>();
        if (query != null && !query.isBlank()) criteria.addAll(listFilters.searchPicker(normalizedType, query));
        criteria.addAll(writer.conditions(normalizedType, criteria));
        List<BaobabOptionItemResponse> items = documentService.getList(normalizedType, criteria, pageSize, 0).stream()
                .map(document -> new LinkedHashMap<>(documentService.toDocumentMap(normalizedType, document)))
                // A picker offers people who can still act; a disabled user stays readable where already named.
                .filter(payload -> !users || !(Boolean.FALSE.equals(payload.get("enabled")) || "Disabled".equals(payload.get("status"))))
                .map(payload -> fieldPolicies.beforeResponse(normalizedType, payload))
                .map(payload -> new BaobabOptionItemResponse(
                        valueAsString(payload, "name"),
                        RecordTitle.of(definition, payload),
                        resolveDocumentDescription(payload)))
                .filter(item -> item.id() != null && !item.id().isBlank())
                .toList();
        return ResponseEntity.ok(new BaobabOptionsResponse(items));
    }

    /** Saves a design, or with {@code check} only says whether it could be saved. */
    @PutMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(T(com.baobab.core.metadata.BResourceDefinition).nameFor(#documentType), 'DESIGN')")
    public ResponseEntity<BaobabDocumentAuthoringRecord> saveAuthoring(
            @PathVariable String documentType,
            @RequestParam(defaultValue = "false") boolean check,
            @RequestBody BaobabDocumentAuthoringRequest request) {
        String type = BResourceDefinition.nameFor(documentType); // "Supplier payment" names SupplierPayment
        runtimeModeGuard.requireAuthoringMutationAllowed();
        requireAuthoringEditable(type);
        request = withoutWorkflowParts(type, request);
        if (check) {
            return ResponseEntity.ok(authoringService.check(type, request));
        }
        var before = resourceRegistry.find(type).orElse(null);
        BaobabDocumentAuthoringRecord record = authoringService.save(type, request);
        resourceRegistry.find(type).ifPresent(after -> DesignChanges.saved(before, after));
        if (record.clientScript() != null) {
            clientScriptService.save(type, record.clientScript());
        }

        caches.shared(BaobabConstants.CacheRegions.METADATA_SCHEMA).evict(type);
        caches.shared(BaobabConstants.CacheRegions.METADATA_AUTHORING).evict(type);
        caches.workspace(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME).clear();

        return ResponseEntity.ok(withWorkflowParts(record));
    }

    /**
     * How each field of a form is shown (Check, Attach, Text Editor...), where the stored type alone does not say,
     * and the target of links whose document is chosen per record. For lists, which do not need the whole design.
     */
    @GetMapping("/{documentType}/field-types")
    @PreAuthorize("hasPermission(#documentType, 'SCHEMA')")
    public Map<String, Map<String, String>> fieldTypes(@PathVariable String documentType) {
        var design = authoring(documentType).extractedSchema();
        Map<String, Map<String, String>> types = new LinkedHashMap<>();
        if (design == null || design.fields() == null) {
            return types;
        }
        design.fields().forEach(field -> {
            Map<String, String> shown = new LinkedHashMap<>();
            shown.put("fieldtype", field.fieldtype());
            if (field.options() != null && "link".equalsIgnoreCase(field.fieldtype())) {
                shown.put("options", field.options());
            }
            types.put(field.fieldname(), shown);
        });
        return types;
    }

    private BaobabDocumentAuthoringRecord authoring(String documentType) {
        Cache cache = caches.shared(BaobabConstants.CacheRegions.METADATA_AUTHORING);
        BaobabDocumentAuthoringRecord cached = cache.get(documentType, BaobabDocumentAuthoringRecord.class);
        if (cached != null) {
            return cached;
        }
        BaobabDocumentAuthoringRecord record = authoringService.find(documentType)
                .orElseThrow(() -> new BaobabNotFoundException("Document type", documentType));
        cache.put(documentType, record);
        return record;
    }

    @GetMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabDocumentAuthoringRecord> getAuthoring(@PathVariable String documentType) {
        return ResponseEntity.ok(withWorkflowParts(authoring(documentType)));
    }

    @DeleteMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<Void> deleteAuthoring(@PathVariable String documentType) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        authoringService.delete(documentType);
        caches.shared(BaobabConstants.CacheRegions.METADATA_SCHEMA).evict(documentType);
        caches.shared(BaobabConstants.CacheRegions.METADATA_AUTHORING).evict(documentType);
        caches.workspace(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME).clear();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{documentType}/client-script")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabClientScriptDefinition> getClientScript(@PathVariable String documentType) {
        return clientScriptService.find(documentType)
                .map(ResponseEntity::ok)
                .orElseThrow(() -> new BaobabNotFoundException("Document type", documentType));
    }

    @PutMapping("/{documentType}/client-script")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabClientScriptDefinition> saveClientScript(
            @PathVariable String documentType,
            @RequestBody BaobabClientScriptDefinition definition) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        requireAuthoringEditable(documentType);

        caches.workspace(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME).clear();

        return ResponseEntity.ok(clientScriptService.save(documentType, definition));
    }

    /**
     * Every document's own actions (approve, dispatch...), by document, for granting them to roles.
     * Documents without any are left out.
     */
    @GetMapping("/actions")
    @PreAuthorize("hasPermission('RolePermission', 'READ')")
    public ResponseEntity<Map<String, List<String>>> getAllActions() {
        Map<String, List<String>> byDocument = new TreeMap<>();
        for (BResourceDefinition definition : resourceRegistry.listAll()) {
            List<String> custom = new ArrayList<>(documentService.declaredActions(definition.resourceName()));
            // Sharing a record is granted like a document's own action, so it's offered beside them instead of typed in.
            if (definition.shareable() && !custom.contains(BaobabRecordAccess.SHARE)) {
                custom.add(BaobabRecordAccess.SHARE);
            }
            // Exporting rows to a file is granted per type too, apart from reading: a list on screen is not a file to keep.
            if (!custom.contains(BaobabRecordAccess.EXPORT)) {
                custom.add(BaobabRecordAccess.EXPORT);
            }
            if (!custom.isEmpty()) {
                byDocument.put(definition.resourceName(), List.copyOf(custom));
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
            throw new BaobabNotFoundException("Document type", documentType);
        }
        List<Map<String, Object>> actions = new ArrayList<>();
        documentService.declaredMethods(documentType).forEach((method, permission) -> {
            Map<String, Object> action = new LinkedHashMap<>();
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
        Cache cache = caches.workspace(BaobabConstants.CacheRegions.METADATA_FORM_RUNTIME);
        BaobabDocumentRuntimeDescriptor cached = cache.get(documentType, BaobabDocumentRuntimeDescriptor.class);
        if (cached != null) {
            return ResponseEntity.ok(cached);
        }

        return resourceRegistry.find(documentType)
                .map(ignored -> {
                    BaobabDocumentRuntimeDescriptor descriptor = documentRuntimeService.runtimeDescriptor(documentType);
                    cache.put(documentType, descriptor);
                    return ResponseEntity.ok(descriptor);
                })
                .orElseThrow(() -> new BaobabNotFoundException("Document type", documentType));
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

package com.baobab.server.api;

import com.baobab.core.document.BaseDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.BaseDocumentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Generic zero-boilerplate document API for metadata-defined Baobab documents.
 */
@RestController
@RequestMapping({ "/api/document", "/api/resource" })
public class BaobabDocumentController {

    private final BaseDocumentService baseDocumentService;

    public BaobabDocumentController(BaseDocumentService baseDocumentService) {
        this.baseDocumentService = baseDocumentService;
    }

    @GetMapping("/{documentType}")
    public List<Map<String, Object>> list(
            @PathVariable String documentType,
            @RequestParam Map<String, String> requestParams,
            @RequestHeader(name = "X-Baobab-Tenant", defaultValue = "default") String tenantId) {
        return withTenant(tenantId, "system", () -> {
            int limit = parseIntOrDefault(requestParams.get("limit"), 20);
            int offset = parseIntOrDefault(requestParams.get("offset"), 0);
            Map<String, String> filters = new LinkedHashMap<>(requestParams);
            filters.remove("limit");
            filters.remove("offset");
            return baseDocumentService.getList(documentType, filters, limit, offset).stream()
                    .map(this::toResponseBody)
                    .toList();
        });
    }

    @GetMapping("/{documentType}/{name}")
    public Map<String, Object> get(
            @PathVariable String documentType,
            @PathVariable String name,
            @RequestHeader(name = "X-Baobab-Tenant", defaultValue = "default") String tenantId) {
        return withTenant(tenantId, "system",
                () -> toResponseBody(baseDocumentService.getDocument(documentType, name)));
    }

    @PostMapping("/{documentType}")
    public ResponseEntity<Map<String, Object>> create(
            @PathVariable String documentType,
            @RequestBody Map<String, Object> requestBody,
            @RequestHeader(name = "X-Baobab-Tenant", defaultValue = "default") String tenantId,
            @RequestHeader(name = "X-Baobab-Actor", defaultValue = "system") String actor) {
        BaseDocument saved = withTenant(tenantId, actor,
                () -> baseDocumentService.create(documentType, actor, requestBody));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponseBody(saved));
    }

    @PutMapping("/{documentType}/{name}")
    public Map<String, Object> update(
            @PathVariable String documentType,
            @PathVariable String name,
            @RequestBody Map<String, Object> requestBody,
            @RequestHeader(name = "X-Baobab-Tenant", defaultValue = "default") String tenantId,
            @RequestHeader(name = "X-Baobab-Actor", defaultValue = "system") String actor) {
        return withTenant(tenantId, actor,
                () -> toResponseBody(baseDocumentService.update(documentType, name, requestBody)));
    }

    @DeleteMapping("/{documentType}/{name}")
    public ResponseEntity<Void> delete(
            @PathVariable String documentType,
            @PathVariable String name,
            @RequestHeader(name = "X-Baobab-Tenant", defaultValue = "default") String tenantId,
            @RequestHeader(name = "X-Baobab-Actor", defaultValue = "system") String actor) {
        withTenant(tenantId, actor, () -> {
            baseDocumentService.delete(documentType, name);
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{documentType}/{name}/method/{method}")
    public Map<String, Object> callMethod(
            @PathVariable String documentType,
            @PathVariable String name,
            @PathVariable String method,
            @RequestBody(required = false) Map<String, Object> args,
            @RequestHeader(name = "X-Baobab-Tenant", defaultValue = "default") String tenantId,
            @RequestHeader(name = "X-Baobab-Actor", defaultValue = "system") String actor) {
        return withTenant(tenantId, actor, () -> {
            BaseDocument document = baseDocumentService.getDocument(documentType, name);
            return baseDocumentService.callMethod(documentType, document, method, args != null ? args : Map.of());
        });
    }

    private <T> T withTenant(String tenantId, String actor, Supplier<T> action) {
        TenantContext.setCurrent(new TenantExecution(tenantId, actor, Set.of(), false));
        try {
            return action.get();
        } finally {
            TenantContext.clear();
        }
    }

    private Map<String, Object> toResponseBody(BaseDocument document) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", document.getId());
        response.put("name", document.getName());
        response.put("tenantId", document.getTenantId());
        response.put("owner", document.getOwner());
        response.put("createdAt", document.getCreatedAt());
        response.put("modifiedAt", document.getModifiedAt());
        response.put("docstatus", document.getDocstatus());
        response.putAll(document.getAdditionalData());
        return response;
    }

    private int parseIntOrDefault(String value, int defaultValue) {
        return value == null || value.isBlank() ? defaultValue : Integer.parseInt(value);
    }
}

package com.baobab.server.api;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.BaseResourceService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
 * Generic zero-boilerplate resource API for metadata-defined Baobab documents.
 *
 * <p>This controller is intentionally narrow for v1: it proves that a resource
 * defined in metadata can be created, fetched, and listed through one standard
 * endpoint family while tenant context is established at the request boundary
 * instead of being trusted from payload data.</p>
 */
@RestController
@RequestMapping("/api/resource")
public class BaobabResourceController {

    private final BaseResourceService baseResourceService;

    public BaobabResourceController(BaseResourceService baseResourceService) {
        this.baseResourceService = baseResourceService;
    }

    @GetMapping("/{doctype}")
    public List<Map<String, Object>> list(
            @PathVariable String doctype,
            @RequestParam Map<String, String> requestParams,
            @RequestHeader("X-Baobab-Tenant") String tenantId
    ) {
        return withTenant(tenantId, "system", () -> {
            int limit = parseIntOrDefault(requestParams.get("limit"), 20);
            int offset = parseIntOrDefault(requestParams.get("offset"), 0);
            Map<String, String> filters = new LinkedHashMap<>(requestParams);
            filters.remove("limit");
            filters.remove("offset");
            return baseResourceService.getList(doctype, filters, limit, offset).stream()
                    .map(this::toResponseBody)
                    .toList();
        });
    }

    @GetMapping("/{doctype}/{name}")
    public Map<String, Object> get(
            @PathVariable String doctype,
            @PathVariable String name,
            @RequestHeader("X-Baobab-Tenant") String tenantId
    ) {
        return withTenant(tenantId, "system", () -> toResponseBody(baseResourceService.getDoc(doctype, name)));
    }

    @PostMapping("/{doctype}")
    public ResponseEntity<Map<String, Object>> create(
            @PathVariable String doctype,
            @RequestBody Map<String, Object> requestBody,
            @RequestHeader("X-Baobab-Tenant") String tenantId,
            @RequestHeader(name = "X-Baobab-Actor", defaultValue = "system") String actor
    ) {
        BaseBResource saved = withTenant(tenantId, actor, () -> baseResourceService.create(doctype, actor, requestBody));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponseBody(saved));
    }

    private <T> T withTenant(String tenantId, String actor, Supplier<T> action) {
        TenantContext.setCurrent(new TenantExecution(tenantId, actor, Set.of(), false));
        try {
            return action.get();
        } finally {
            TenantContext.clear();
        }
    }

    private Map<String, Object> toResponseBody(BaseBResource resource) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", resource.getId());
        response.put("name", resource.getName());
        response.put("tenantId", resource.getTenantId());
        response.put("owner", resource.getOwner());
        response.put("createdAt", resource.getCreatedAt());
        response.put("modifiedAt", resource.getModifiedAt());
        response.put("docstatus", resource.getDocstatus());
        response.putAll(resource.getAdditionalData());
        return response;
    }

    private int parseIntOrDefault(String value, int defaultValue) {
        return value == null || value.isBlank() ? defaultValue : Integer.parseInt(value);
    }
}

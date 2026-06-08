package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.persistence.FilterCriterion;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.function.Supplier;

/**
 * Generic zero-boilerplate document API for metadata-defined Baobab documents.
 */
@RestController
@RequestMapping({ "/api/document", "/api/resource" })
public class BaobabDocumentController {

    private final DocumentService<BaobabDocument> documentService;

    public BaobabDocumentController(DocumentService<BaobabDocument> documentService) {
        this.documentService = documentService;
    }

    @GetMapping("/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<List<?>> getList(@PathVariable String documentType,
            @RequestParam(required = false) String filters,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        return withTenant(documentType, "read", () -> {
            List<FilterCriterion> filterCriteria = parseFilters(filters);
            return ResponseEntity.ok(documentService.getList(documentType, filterCriteria, limit, offset));
        });
    }

    @GetMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<?> getDocument(@PathVariable String documentType, @PathVariable String name) {
        return withTenant(documentType, "read", () -> {
            return documentService.getDocument(documentType, name)
                    .map(ResponseEntity::ok)
                    .orElse(ResponseEntity.notFound().build());
        });
    }

    @PostMapping("/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'CREATE')")
    public ResponseEntity<?> insert(@PathVariable String documentType, @RequestBody Map<String, Object> data) {
        return withTenant(documentType, "create", () -> {
            GenericDocument doc = new GenericDocument();
            doc.setResourceType(documentType);
            doc.setData(data);
            return ResponseEntity.status(HttpStatus.CREATED).body(documentService.insert(documentType, doc));
        });
    }

    @PutMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'WRITE')")
    public ResponseEntity<?> save(@PathVariable String documentType, @PathVariable String name,
            @RequestBody Map<String, Object> data) {
        return withTenant(documentType, "write", () -> {
            BaobabDocument doc = documentService.getDocument(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            doc.setData(data);
            return ResponseEntity.ok(documentService.save(doc));
        });
    }

    @DeleteMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'DELETE')")
    public ResponseEntity<Void> delete(@PathVariable String documentType, @PathVariable String name) {
        return withTenant(documentType, "delete", () -> {
            BaobabDocument doc = documentService.getDocument(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            documentService.delete(doc);
            return ResponseEntity.noContent().build();
        });
    }

    @PostMapping("/{documentType}/{name}/method/{method}")
    @PreAuthorize("hasPermission(#documentType, 'WRITE')")
    public ResponseEntity<?> callMethod(@PathVariable String documentType,
            @PathVariable String name,
            @PathVariable String method,
            @RequestBody(required = false) Map<String, Object> args) {
        return withTenant(documentType, "write", () -> {
            BaobabDocument doc = documentService.getDocument(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            Object result = documentService.callWhitelistedMethod(method, doc, args != null ? args : Map.of());
            return ResponseEntity.ok(result);
        });
    }

    private <T> T withTenant(String documentType, String action, Supplier<T> operation) {
        // Simple mock for now - in reality this should use the SecurityService to
        // verify access
        // and set the current tenant based on request headers or user context.
        TenantContext.setCurrent(new TenantExecution("default", "system", Set.of(), false));
        try {
            return operation.get();
        } finally {
            TenantContext.clear();
        }
    }

    private List<FilterCriterion> parseFilters(String filtersJson) {
        // Minimal implementation for now
        return Collections.emptyList();
    }
}

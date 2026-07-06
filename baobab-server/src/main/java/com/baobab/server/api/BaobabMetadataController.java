package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRequest;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRecord;
import com.baobab.server.authoring.BaobabDocTypeAuthoringService;
import com.baobab.server.authoring.BaobabDocumentRuntimeService;
import com.baobab.server.authoring.BaobabDocumentRuntimeDescriptor;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/core/document", "/api/core/doctype"})
public class BaobabMetadataController {

    private final BResourceRegistry resourceRegistry;
    private final BaobabDocTypeAuthoringService authoringService;
    private final BaobabClientScriptService clientScriptService;
    private final BaobabDocumentRuntimeService documentRuntimeService;
    private final BaobabRuntimeModeGuard runtimeModeGuard;

    public BaobabMetadataController(
            BResourceRegistry resourceRegistry,
            BaobabDocTypeAuthoringService authoringService,
            BaobabClientScriptService clientScriptService,
            BaobabDocumentRuntimeService documentRuntimeService,
            BaobabRuntimeModeGuard runtimeModeGuard) {
        this.resourceRegistry = resourceRegistry;
        this.authoringService = authoringService;
        this.clientScriptService = clientScriptService;
        this.documentRuntimeService = documentRuntimeService;
        this.runtimeModeGuard = runtimeModeGuard;
    }

    @GetMapping("/{documentType}/schema")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<BResourceDefinition> getSchema(@PathVariable String documentType) {
        return resourceRegistry.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabDocTypeAuthoringRecord> saveAuthoring(
            @PathVariable String documentType,
            @RequestBody BaobabDocTypeAuthoringRequest request) {
        runtimeModeGuard.requireAuthoringMutationAllowed();
        requireAuthoringEditable(documentType);
        BaobabDocTypeAuthoringRecord record = authoringService.save(documentType, request);
        if (record.clientScript() != null) {
            clientScriptService.save(documentType, record.clientScript());
        }
        return ResponseEntity.ok(record);
    }

    @GetMapping("/{documentType}/authoring")
    @PreAuthorize("hasPermission(#documentType, 'DESIGN')")
    public ResponseEntity<BaobabDocTypeAuthoringRecord> getAuthoring(@PathVariable String documentType) {
        return authoringService.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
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
        return ResponseEntity.ok(clientScriptService.save(documentType, definition));
    }

    @GetMapping("/{documentType}/form-runtime")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<BaobabDocumentRuntimeDescriptor> getFormRuntime(@PathVariable String documentType) {
        return resourceRegistry.find(documentType)
                .map(ignored -> ResponseEntity.ok(documentRuntimeService.runtimeDescriptor(documentType)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private void requireAuthoringEditable(String documentType) {
        resourceRegistry.find(documentType)
                .filter(BResourceDefinition::coreDocument)
                .ifPresent(definition -> {
                    runtimeModeGuard.requireCoreDocumentAuthoringAllowed();
                });
    }
}

package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabClientScriptService;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRequest;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRecord;
import com.baobab.server.authoring.BaobabDocTypeAuthoringService;
import com.baobab.server.authoring.BaobabDocumentRuntimeDescriptor;
import org.springframework.http.ResponseEntity;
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

    public BaobabMetadataController(
            BResourceRegistry resourceRegistry,
            BaobabDocTypeAuthoringService authoringService,
            BaobabClientScriptService clientScriptService) {
        this.resourceRegistry = resourceRegistry;
        this.authoringService = authoringService;
        this.clientScriptService = clientScriptService;
    }

    @GetMapping("/{documentType}/schema")
    public ResponseEntity<BResourceDefinition> getSchema(@PathVariable String documentType) {
        return resourceRegistry.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/{documentType}/authoring")
    public ResponseEntity<BaobabDocTypeAuthoringRecord> saveAuthoring(
            @PathVariable String documentType,
            @RequestBody BaobabDocTypeAuthoringRequest request) {
        BaobabDocTypeAuthoringRecord record = authoringService.save(documentType, request);
        if (request.clientScript() != null) {
            clientScriptService.save(documentType, request.clientScript());
        }
        return ResponseEntity.ok(record);
    }

    @GetMapping("/{documentType}/authoring")
    public ResponseEntity<BaobabDocTypeAuthoringRecord> getAuthoring(@PathVariable String documentType) {
        return authoringService.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{documentType}/client-script")
    public ResponseEntity<BaobabClientScriptDefinition> getClientScript(@PathVariable String documentType) {
        return clientScriptService.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/{documentType}/client-script")
    public ResponseEntity<BaobabClientScriptDefinition> saveClientScript(
            @PathVariable String documentType,
            @RequestBody BaobabClientScriptDefinition definition) {
        return ResponseEntity.ok(clientScriptService.save(documentType, definition));
    }

    @GetMapping("/{documentType}/form-runtime")
    public ResponseEntity<BaobabDocumentRuntimeDescriptor> getFormRuntime(@PathVariable String documentType) {
        return resourceRegistry.find(documentType)
                .map(ignored -> ResponseEntity.ok(clientScriptService.runtimeDescriptor(documentType)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}

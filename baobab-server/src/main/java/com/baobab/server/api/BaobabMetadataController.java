package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.server.authoring.BaobabClientScriptDefinition;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRequest;
import com.baobab.server.authoring.BaobabDocTypeAuthoringRecord;
import com.baobab.server.authoring.BaobabDocTypeAuthoringService;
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

    public BaobabMetadataController(
            BResourceRegistry resourceRegistry,
            BaobabDocTypeAuthoringService authoringService) {
        this.resourceRegistry = resourceRegistry;
        this.authoringService = authoringService;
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
        return ResponseEntity.ok(authoringService.save(documentType, request));
    }

    @GetMapping("/{documentType}/authoring")
    public ResponseEntity<BaobabDocTypeAuthoringRecord> getAuthoring(@PathVariable String documentType) {
        return authoringService.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{documentType}/client-script")
    public ResponseEntity<BaobabClientScriptDefinition> getClientScript(@PathVariable String documentType) {
        return authoringService.findClientScript(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}

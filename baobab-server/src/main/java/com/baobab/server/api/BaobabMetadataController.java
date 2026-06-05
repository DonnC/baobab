package com.baobab.server.api;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/core/document", "/api/core/doctype"})
public class BaobabMetadataController {

    private final BResourceRegistry resourceRegistry;

    public BaobabMetadataController(BResourceRegistry resourceRegistry) {
        this.resourceRegistry = resourceRegistry;
    }

    @GetMapping("/{documentType}/schema")
    public ResponseEntity<BResourceDefinition> getSchema(@PathVariable String documentType) {
        return resourceRegistry.find(documentType)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}

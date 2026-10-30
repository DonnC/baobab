package com.baobab.server.authoring;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

@Service
public class BaobabDocumentDefinitionService {

    private final BaobabDocumentAuthoringService authoringService;
    private final BResourceRegistry resourceRegistry;
    private final BaobabVantSchemaSynthesizer vantSchemaSynthesizer;

    public BaobabDocumentDefinitionService(
            BaobabDocumentAuthoringService authoringService,
            BResourceRegistry resourceRegistry,
            BaobabVantSchemaSynthesizer vantSchemaSynthesizer) {
        this.authoringService = authoringService;
        this.resourceRegistry = resourceRegistry;
        this.vantSchemaSynthesizer = vantSchemaSynthesizer;
    }

    public JsonNode resolveForRuntime(String documentType) {
        return authoringService.find(documentType)
                .map(BaobabDocumentAuthoringRecord::vantSchema)
                .orElseGet(() -> resourceRegistry.find(documentType)
                        .map(vantSchemaSynthesizer::synthesize)
                        .orElseThrow(() -> new IllegalArgumentException("Unknown document: " + documentType)));
    }

    public BResourceDefinition requireDefinition(String documentType) {
        return resourceRegistry.find(documentType)
                .orElseThrow(() -> new IllegalArgumentException("Unknown document: " + documentType));
    }
}

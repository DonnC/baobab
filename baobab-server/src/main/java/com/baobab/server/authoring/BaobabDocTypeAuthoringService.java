package com.baobab.server.authoring;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class BaobabDocTypeAuthoringService {

    private final BaobabDocTypeAuthoringStore store;
    private final BResourceRegistry resourceRegistry;
    private final BaobabExtractedSchemaMapper extractedSchemaMapper;
    private final BaobabAuthoringContractFactory contractFactory;

    public BaobabDocTypeAuthoringService(
            BaobabDocTypeAuthoringStore store,
            BResourceRegistry resourceRegistry,
            BaobabExtractedSchemaMapper extractedSchemaMapper,
            BaobabAuthoringContractFactory contractFactory) {
        this.store = store;
        this.resourceRegistry = resourceRegistry;
        this.extractedSchemaMapper = extractedSchemaMapper;
        this.contractFactory = contractFactory;
    }

    public BaobabDocTypeAuthoringRecord save(String documentType, BaobabDocTypeAuthoringRequest request) {
        JsonNode sanitizedSchema = contractFactory.stripDetachedClientScript(request.vantSchema());
        BaobabExtractedSchemaContract normalizedContract = contractFactory.build(
                documentType,
                sanitizedSchema,
                request.extractedSchema());
        resourceRegistry.register(extractedSchemaMapper.map(normalizedContract));

        BaobabClientScriptDefinition clientScript = request.clientScript();
        if (clientScript == null) {
            String extractedScript = contractFactory.extractInlineClientScript(request.vantSchema());
            if (extractedScript != null) {
                clientScript = new BaobabClientScriptDefinition(extractedScript, true, "1", null);
            }
        }

        BaobabDocTypeAuthoringRecord record = new BaobabDocTypeAuthoringRecord(
                documentType,
                sanitizedSchema,
                normalizedContract,
                clientScript);
        return store.save(record);
    }

    public Optional<BaobabDocTypeAuthoringRecord> find(String documentType) {
        return store.find(documentType);
    }

    public Optional<BaobabClientScriptDefinition> findClientScript(String documentType) {
        return find(documentType).map(BaobabDocTypeAuthoringRecord::clientScript);
    }
}

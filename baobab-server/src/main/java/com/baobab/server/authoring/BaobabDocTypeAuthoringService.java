package com.baobab.server.authoring;

import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class BaobabDocTypeAuthoringService {

    private final BaobabDocTypeAuthoringStore store;
    private final BResourceRegistry resourceRegistry;
    private final BaobabExtractedSchemaMapper extractedSchemaMapper;
    private final ObjectMapper objectMapper;

    public BaobabDocTypeAuthoringService(
            BaobabDocTypeAuthoringStore store,
            BResourceRegistry resourceRegistry,
            BaobabExtractedSchemaMapper extractedSchemaMapper,
            ObjectMapper objectMapper) {
        this.store = store;
        this.resourceRegistry = resourceRegistry;
        this.extractedSchemaMapper = extractedSchemaMapper;
        this.objectMapper = objectMapper;
    }

    public BaobabDocTypeAuthoringRecord save(String documentType, BaobabDocTypeAuthoringRequest request) {
        BaobabExtractedSchemaContract normalizedContract = normalizeContract(documentType, request.extractedSchema());
        resourceRegistry.register(extractedSchemaMapper.map(normalizedContract));

        BaobabDocTypeAuthoringRecord record = new BaobabDocTypeAuthoringRecord(
                documentType,
                normalizeSchema(request.vantSchema()),
                normalizedContract,
                request.clientScript());
        return store.save(record);
    }

    public Optional<BaobabDocTypeAuthoringRecord> find(String documentType) {
        return store.find(documentType);
    }

    public Optional<BaobabClientScriptDefinition> findClientScript(String documentType) {
        return find(documentType).map(BaobabDocTypeAuthoringRecord::clientScript);
    }

    private BaobabExtractedSchemaContract normalizeContract(
            String documentType,
            BaobabExtractedSchemaContract contract) {
        return new BaobabExtractedSchemaContract(
                documentType,
                contract.resourceLabel(),
                contract.module(),
                contract.tableName(),
                contract.tenantScoped(),
                contract.autoname(),
                contract.trackChanges(),
                contract.isChildDoctype(),
                contract.fields());
    }

    private JsonNode normalizeSchema(JsonNode schema) {
        return schema == null ? objectMapper.createObjectNode() : schema.deepCopy();
    }
}

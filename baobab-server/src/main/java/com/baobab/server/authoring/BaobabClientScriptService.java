package com.baobab.server.authoring;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.ClientScript;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class BaobabClientScriptService {

    private static final Duration CLIENT_SCRIPT_CACHE_TTL = Duration.ofMinutes(5);

    private final BaobabDB baobabDB;
    private final DocumentService<BaobabDocument> documentService;
    private final BResourceRegistry resourceRegistry;
    private final BaobabCacheRegion clientScriptCache;

    public BaobabClientScriptService(
            BaobabDB baobabDB,
            DocumentService<BaobabDocument> documentService,
            BResourceRegistry resourceRegistry,
            BaobabCacheManager cacheManager) {
        this.baobabDB = baobabDB;
        this.documentService = documentService;
        this.resourceRegistry = resourceRegistry;
        this.clientScriptCache = cacheManager.region(BaobabConstants.CacheRegions.CLIENT_SCRIPTS);
    }

    public BaobabClientScriptDefinition save(String documentType, BaobabClientScriptDefinition definition) {
        GenericDocument document = findDocument(documentType).orElseGet(GenericDocument::new);
        if (document.getName() == null || document.getName().isBlank()) {
            document.setName(documentType);
        }
        document.setResourceType(BaobabConstants.Resources.CLIENT_SCRIPT);
        document.getData().put(BaobabConstants.ClientScriptFields.DOCUMENT_TYPE, documentType);
        document.getData().put(BaobabConstants.ClientScriptFields.SCRIPT, definition.script());
        document.getData().put(BaobabConstants.ClientScriptFields.ENABLED, definition.enabled());
        document.getData().put(BaobabConstants.ClientScriptFields.SCRIPT_VERSION, definition.version());
        putMetadata(document, definition.metadata());

        BaobabDocument savedDocument = documentService.save(document);
        BaobabClientScriptDefinition saved = toDefinition(savedDocument);
        if (saved.metadata() == null && definition.metadata() != null && !definition.metadata().isEmpty()) {
            saved = new BaobabClientScriptDefinition(
                    saved.script(),
                    saved.enabled(),
                    saved.version(),
                    definition.metadata());
        }
        clientScriptCache.put(cacheKey(documentType), saved, CLIENT_SCRIPT_CACHE_TTL);
        return saved;
    }

    public Optional<BaobabClientScriptDefinition> find(String documentType) {
        return clientScriptCache.get(cacheKey(documentType), BaobabClientScriptDefinition.class)
                .or(() -> findDocument(documentType).map(document -> {
                    BaobabClientScriptDefinition definition = toDefinition(document);
                    clientScriptCache.put(cacheKey(documentType), definition, CLIENT_SCRIPT_CACHE_TTL);
                    return definition;
                }));
    }

    private Optional<GenericDocument> findDocument(String documentType) {
        List<? extends BaobabDocument> results = baobabDB.getList(
                definition(),
                List.of(new FilterCriterion(
                        BaobabConstants.ClientScriptFields.DOCUMENT_TYPE,
                        SqlFilterOperator.EQ,
                        documentType)),
                1,
                0);
        return results.stream()
                .findFirst()
                .map(document -> (GenericDocument) document);
    }

    private BResourceDefinition definition() {
        return resourceRegistry.find(BaobabConstants.Resources.CLIENT_SCRIPT)
                .orElseThrow(() -> new BaobabConfigurationException("ClientScript metadata is not registered"));
    }

    @SuppressWarnings("unchecked")
    private BaobabClientScriptDefinition toDefinition(BaobabDocument document) {
        if (document instanceof ClientScript clientScript) {
            return new BaobabClientScriptDefinition(
                    stringValue(clientScript.getScript()),
                    Boolean.TRUE.equals(clientScript.getEnabled()),
                    stringValue(clientScript.getScriptVersion()),
                    clientScript.getMetadata());
        }

        Object metadata = document.getData().get(BaobabConstants.ClientScriptFields.METADATA);
        return new BaobabClientScriptDefinition(
                stringValue(document.getData().get(BaobabConstants.ClientScriptFields.SCRIPT)),
                Boolean.TRUE.equals(document.getData().get(BaobabConstants.ClientScriptFields.ENABLED)),
                stringValue(document.getData().get(BaobabConstants.ClientScriptFields.SCRIPT_VERSION)),
                metadata instanceof Map<?, ?> map ? (Map<String, Object>) map : null);
    }

    private void putMetadata(GenericDocument document, Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            document.getData().remove(BaobabConstants.ClientScriptFields.METADATA);
            return;
        }
        document.getData().put(BaobabConstants.ClientScriptFields.METADATA, metadata);
    }

    private String cacheKey(String documentType) {
        return documentType.toLowerCase();
    }

    private String stringValue(Object value) {
        return value == null ? null : value.toString();
    }
}

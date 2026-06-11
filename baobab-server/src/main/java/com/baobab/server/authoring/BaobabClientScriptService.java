package com.baobab.server.authoring;

import com.baobab.core.Baobab;
import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.cache.BaobabCacheRegion;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class BaobabClientScriptService {

    private static final Duration CLIENT_SCRIPT_CACHE_TTL = Duration.ofMinutes(5);

    private final BaobabDB baobabDB;
    private final BResourceRegistry resourceRegistry;
    private final BaobabCacheRegion clientScriptCache;

    public BaobabClientScriptService(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry,
            BaobabCacheManager cacheManager) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.clientScriptCache = cacheManager.region(BaobabConstants.CacheRegions.CLIENT_SCRIPTS);
    }

    public BaobabClientScriptDefinition save(String documentType, BaobabClientScriptDefinition definition) {
        GenericDocument document = findDocument(documentType).orElseGet(GenericDocument::new);
        boolean isNew = document.getId() == null;
        Instant now = Instant.now();
        String actor = currentActor();

        if (isNew) {
            document.setId(UUID.randomUUID());
            document.setName(documentType);
            document.setCreatedAt(now);
            document.setCreatedBy(actor);
            document.setTenantId(Baobab.tenant());
            document.setOwner(actor);
            document.setDocstatus(BaobabConstants.DOCSTATUS_DRAFT);
            document.setVersion(0L);
        }

        document.setModifiedAt(now);
        document.setModifiedBy(actor);
        document.setOwner(actor);
        document.getData().put(BaobabConstants.ClientScriptFields.DOCUMENT_TYPE, documentType);
        document.getData().put(BaobabConstants.ClientScriptFields.SCRIPT, definition.script());
        document.getData().put(BaobabConstants.ClientScriptFields.ENABLED, definition.enabled());
        document.getData().put(BaobabConstants.ClientScriptFields.SCRIPT_VERSION, definition.version());
        putMetadata(document, definition.metadata());

        baobabDB.save(definition(), document);
        BaobabClientScriptDefinition saved = toDefinition(document);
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

    public BaobabDocumentRuntimeDescriptor runtimeDescriptor(String documentType) {
        BResourceDefinition documentSchema = resourceRegistry.find(documentType)
                .orElseThrow(() -> new BaobabConfigurationException("Unknown document: " + documentType));
        BaobabClientScriptDefinition clientScript = find(documentType)
                .orElse(BaobabClientScriptDefinition.disabled(documentType));
        return new BaobabDocumentRuntimeDescriptor(
                documentType,
                documentSchema,
                clientScript,
                new BaobabClientScriptEditorDescriptor(
                        BaobabConstants.ClientScriptEditor.PROVIDER,
                        BaobabConstants.ClientScriptEditor.LANGUAGE,
                        BaobabConstants.ClientScriptEditor.RUNTIME_API,
                        true,
                        true));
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
    private BaobabClientScriptDefinition toDefinition(GenericDocument document) {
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

    private String currentActor() {
        String userName = Baobab.user().getUserName();
        return userName == null || userName.isBlank() ? BaobabConstants.DEFAULT_ACTOR : userName;
    }

    private String stringValue(Object value) {
        return value == null ? null : value.toString();
    }
}

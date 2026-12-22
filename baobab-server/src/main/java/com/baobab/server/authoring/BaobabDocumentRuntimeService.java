package com.baobab.server.authoring;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.workflow.WorkflowCatalog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class BaobabDocumentRuntimeService {

    private final BaobabDocumentDefinitionService documentDefinitionService;
    private final BaobabClientScriptService clientScriptService;
    private final BaobabSecurityService securityService;
    private final BaobabDocumentCustomizationService customizationService;
    private final ObjectProvider<WorkflowCatalog> workflows;

    public BaobabDocumentRuntimeService(
            BaobabDocumentDefinitionService documentDefinitionService,
            BaobabClientScriptService clientScriptService,
            BaobabSecurityService securityService,
            BaobabDocumentCustomizationService customizationService,
            ObjectProvider<WorkflowCatalog> workflows) {
        this.customizationService = customizationService;
        this.workflows = workflows;
        this.documentDefinitionService = documentDefinitionService;
        this.clientScriptService = clientScriptService;
        this.securityService = securityService;
    }

    public BaobabDocumentRuntimeDescriptor runtimeDescriptor(String documentType) {
        try {
            return new BaobabDocumentRuntimeDescriptor(
                    documentType,
                    tracked(documentType, documentDefinitionService.resolveForRuntime(documentType)),
                    documentDefinitionService.requireDefinition(documentType),
                    clientScriptService.find(documentType)
                            .orElse(BaobabClientScriptDefinition.disabled(documentType)),
                    new BaobabClientScriptEditorDescriptor(
                            com.baobab.core.utils.BaobabConstants.ClientScriptEditor.PROVIDER,
                            com.baobab.core.utils.BaobabConstants.ClientScriptEditor.LANGUAGE,
                            com.baobab.core.utils.BaobabConstants.ClientScriptEditor.RUNTIME_API,
                            true,
                            true),
                    withWorkflow(documentType, securityService.buildRuntimeMetadata(documentType)),
                    customizationService.vantCustomizations(documentType));
        } catch (IllegalArgumentException exception) {
            throw new BaobabConfigurationException(exception.getMessage());
        }
    }

    /** Tells a form whether its document has a workflow, so forms without one never ask for workflow status. */
    private Map<String, Object> withWorkflow(String documentType, Map<String, Object> metadata) {
        WorkflowCatalog catalog = workflows.getIfAvailable();
        if (catalog == null || !catalog.governs(documentType)) {
            return metadata;
        }
        Map<String, Object> copy = new LinkedHashMap<>(metadata == null ? Map.of() : metadata);
        copy.put("workflow", true);
        return copy;
    }

    /** A form with a workflow shows its change history and records views, as the server does for it. */
    private JsonNode tracked(String documentType, JsonNode schema) {
        WorkflowCatalog catalog = workflows.getIfAvailable();
        if (catalog == null || !catalog.governs(documentType) || !(schema instanceof ObjectNode object)) {
            return schema;
        }
        ObjectNode copy = object.deepCopy();
        JsonNode metadata = copy.get("metadata");
        ObjectNode target = metadata instanceof ObjectNode node ? node : copy.putObject("metadata");
        target.put("track_changes", true);
        target.put("track_views", true);
        return copy;
    }
}

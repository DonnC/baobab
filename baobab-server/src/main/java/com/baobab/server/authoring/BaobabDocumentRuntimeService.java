package com.baobab.server.authoring;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.workflow.WorkflowCatalog;
import com.baobab.server.workflow.WorkflowForm;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class BaobabDocumentRuntimeService {

    private final BaobabDocumentDefinitionService documentDefinitionService;
    private final BaobabClientScriptService clientScriptService;
    private final BaobabSecurityService securityService;
    private final BaobabDocumentCustomizationService customizationService;
    private final ObjectProvider<WorkflowCatalog> workflows;
    private final ObjectProvider<WorkflowForm> workflowForm;

    public BaobabDocumentRuntimeService(
            BaobabDocumentDefinitionService documentDefinitionService,
            BaobabClientScriptService clientScriptService,
            BaobabSecurityService securityService,
            BaobabDocumentCustomizationService customizationService,
            ObjectProvider<WorkflowCatalog> workflows,
            ObjectProvider<WorkflowForm> workflowForm) {
        this.workflowForm = workflowForm;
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
                    tracked(documentType, ChildTableColumns.fill(documentDefinitionService.resolveForRuntime(documentType), this::childForm)),
                    documentDefinitionService.requireDefinition(documentType),
                    clientScriptService.runnable(documentType)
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

    /** A child document's form for its table's columns, or none when the document is unknown. */
    private JsonNode childForm(String documentType) {
        try {
            return documentDefinitionService.resolveForRuntime(documentType);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    /** Tells a form whether its document has a workflow, so forms without one never ask for workflow status. */
    private Map<String, Object> withWorkflow(String documentType, Map<String, Object> metadata) {
        WorkflowCatalog catalog = workflows.getIfAvailable();
        if (catalog == null || !catalog.involves(documentType)) {
            return metadata;
        }
        Map<String, Object> copy = new LinkedHashMap<>(metadata == null ? Map.of() : metadata);
        copy.put("workflow", true);
        return copy;
    }

    /** A form with a workflow keeps its state field, hidden, and its change history, as the server keeps them. */
    private JsonNode tracked(String documentType, JsonNode schema) {
        WorkflowForm form = workflowForm.getIfAvailable();
        return form == null ? schema : form.present(documentType, schema);
    }
}

package com.baobab.server.authoring;

import com.baobab.core.exception.BaobabConfigurationException;
import org.springframework.stereotype.Service;

@Service
public class BaobabDocumentRuntimeService {

    private final BaobabDocumentDefinitionService documentDefinitionService;
    private final BaobabClientScriptService clientScriptService;

    public BaobabDocumentRuntimeService(
            BaobabDocumentDefinitionService documentDefinitionService,
            BaobabClientScriptService clientScriptService) {
        this.documentDefinitionService = documentDefinitionService;
        this.clientScriptService = clientScriptService;
    }

    public BaobabDocumentRuntimeDescriptor runtimeDescriptor(String documentType) {
        try {
            return new BaobabDocumentRuntimeDescriptor(
                    documentType,
                    documentDefinitionService.resolveForRuntime(documentType),
                    documentDefinitionService.requireDefinition(documentType),
                    clientScriptService.find(documentType)
                            .orElse(BaobabClientScriptDefinition.disabled(documentType)),
                    new BaobabClientScriptEditorDescriptor(
                            com.baobab.core.utils.BaobabConstants.ClientScriptEditor.PROVIDER,
                            com.baobab.core.utils.BaobabConstants.ClientScriptEditor.LANGUAGE,
                            com.baobab.core.utils.BaobabConstants.ClientScriptEditor.RUNTIME_API,
                            true,
                            true));
        } catch (IllegalArgumentException exception) {
            throw new BaobabConfigurationException(exception.getMessage());
        }
    }
}

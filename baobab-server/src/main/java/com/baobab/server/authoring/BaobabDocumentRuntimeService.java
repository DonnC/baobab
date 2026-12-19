package com.baobab.server.authoring;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabSecurityService;
import org.springframework.stereotype.Service;

@Service
public class BaobabDocumentRuntimeService {

    private final BaobabDocumentDefinitionService documentDefinitionService;
    private final BaobabClientScriptService clientScriptService;
    private final BaobabSecurityService securityService;
    private final BaobabDocumentCustomizationService customizationService;

    public BaobabDocumentRuntimeService(
            BaobabDocumentDefinitionService documentDefinitionService,
            BaobabClientScriptService clientScriptService,
            BaobabSecurityService securityService,
            BaobabDocumentCustomizationService customizationService) {
        this.customizationService = customizationService;
        this.documentDefinitionService = documentDefinitionService;
        this.clientScriptService = clientScriptService;
        this.securityService = securityService;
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
                            true),
                    securityService.buildRuntimeMetadata(documentType),
                    customizationService.vantCustomizations(documentType));
        } catch (IllegalArgumentException exception) {
            throw new BaobabConfigurationException(exception.getMessage());
        }
    }
}

package com.baobab.server.runtime;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.runtime.BaobabRuntimeMode;
import com.baobab.server.config.BaobabRuntimeProperties;
import org.springframework.stereotype.Service;

@Service
public class BaobabRuntimeModeGuard {

    private final BaobabRuntimeProperties properties;

    public BaobabRuntimeModeGuard(BaobabRuntimeProperties properties) {
        this.properties = properties;
    }

    public BaobabRuntimeMode mode() {
        return properties.resolvedMode();
    }

    public void requireAuthoringMutationAllowed() {
        if (!mode().allowsAuthoringMutation()) {
            throw new BaobabPermissionDeniedException(
                    "Document authoring changes are only allowed when Baobab runs in builder mode.");
        }
    }

    public boolean allowsCoreDocumentAuthoring() {
        return properties.isAllowCoreDocumentAuthoring();
    }

    public void requireCoreDocumentAuthoringAllowed() {
        if (!allowsCoreDocumentAuthoring()) {
            throw new BaobabPermissionDeniedException(
                    "Core document authoring is locked. Enable baobab.runtime.allow-core-document-authoring=true when contributing to Baobab from source.");
        }
    }
}

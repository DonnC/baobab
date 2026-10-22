package com.baobab.server.config;

import com.baobab.core.runtime.BaobabRuntimeMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "baobab.runtime")
public class BaobabRuntimeProperties {

    private String mode = BaobabRuntimeMode.BUILDER.wireValue();
    private boolean allowCoreDocumentAuthoring = false;

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public boolean isAllowCoreDocumentAuthoring() {
        return allowCoreDocumentAuthoring;
    }

    public void setAllowCoreDocumentAuthoring(boolean allowCoreDocumentAuthoring) {
        this.allowCoreDocumentAuthoring = allowCoreDocumentAuthoring;
    }

    public BaobabRuntimeMode resolvedMode() {
        return BaobabRuntimeMode.from(mode);
    }
}

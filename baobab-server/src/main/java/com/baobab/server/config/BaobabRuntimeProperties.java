package com.baobab.server.config;

import com.baobab.core.runtime.BaobabRuntimeMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "baobab.runtime")
public class BaobabRuntimeProperties {

    private String mode = BaobabRuntimeMode.BUILDER.wireValue();

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public BaobabRuntimeMode resolvedMode() {
        return BaobabRuntimeMode.from(mode);
    }
}

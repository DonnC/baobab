package com.baobab.server.authoring;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

public record BaobabClientScriptDefinition(
        @JsonProperty("script") String script,
        @JsonProperty("enabled") Boolean enabled,
        @JsonProperty("version") String version,
        @JsonProperty("metadata") Map<String, Object> metadata) {

    /** A script sent without saying whether it is on is on when it has content: saving one means using it. */
    public BaobabClientScriptDefinition {
        if (enabled == null) {
            enabled = script != null && !script.isBlank();
        }
    }

    public static BaobabClientScriptDefinition disabled(String documentType) {
        return new BaobabClientScriptDefinition(
                "",
                false,
                "0",
                Map.of("document_type", documentType));
    }
}

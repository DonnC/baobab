package com.baobab.server.authoring;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

public record BaobabClientScriptDefinition(
        @JsonProperty("script") String script,
        @JsonProperty("enabled") boolean enabled,
        @JsonProperty("version") String version,
        @JsonProperty("metadata") Map<String, Object> metadata) {

    public static BaobabClientScriptDefinition disabled(String documentType) {
        return new BaobabClientScriptDefinition(
                "",
                false,
                "0",
                Map.of("document_type", documentType));
    }
}

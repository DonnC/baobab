package com.baobab.server.authoring;

import com.fasterxml.jackson.annotation.JsonProperty;

public record BaobabClientScriptEditorDescriptor(
        @JsonProperty("provider") String provider,
        @JsonProperty("language") String language,
        @JsonProperty("runtime_api") String runtimeApi,
        @JsonProperty("autocomplete") boolean autocomplete,
        @JsonProperty("preview_supported") boolean previewSupported) {
}

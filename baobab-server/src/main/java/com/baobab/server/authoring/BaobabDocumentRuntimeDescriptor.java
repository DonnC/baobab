package com.baobab.server.authoring;

import com.baobab.core.metadata.BResourceDefinition;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

public record BaobabDocumentRuntimeDescriptor(
        @JsonProperty("document_type") String documentType,
        @JsonProperty("vant_schema") JsonNode vantSchema,
        @JsonProperty("document_schema") BResourceDefinition documentSchema,
        @JsonProperty("client_script") BaobabClientScriptDefinition clientScript,
        @JsonProperty("script_editor") BaobabClientScriptEditorDescriptor scriptEditor,
        @JsonProperty("runtime_metadata") Map<String, Object> runtimeMetadata) {
}

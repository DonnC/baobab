package com.baobab.server.authoring;

import com.baobab.core.metadata.BResourceDefinition;
import com.fasterxml.jackson.annotation.JsonProperty;

public record BaobabDocumentRuntimeDescriptor(
        @JsonProperty("document_type") String documentType,
        @JsonProperty("document_schema") BResourceDefinition documentSchema,
        @JsonProperty("client_script") BaobabClientScriptDefinition clientScript,
        @JsonProperty("script_editor") BaobabClientScriptEditorDescriptor scriptEditor) {
}

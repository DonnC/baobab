package com.baobab.server.authoring;

import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;

public record BaobabDocumentAuthoringRequest(
        @JsonProperty("vant_schema") JsonNode vantSchema,
        @JsonProperty("extracted_schema") BaobabExtractedSchemaContract extractedSchema,
        @JsonProperty("client_script") BaobabClientScriptDefinition clientScript) {
}

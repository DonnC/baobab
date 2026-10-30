package com.baobab.server.authoring;

import com.baobab.core.schema.BaobabExtractedSchemaContract;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

public record BaobabDocumentAuthoringRecord(
        @JsonProperty("document_type") String documentType,
        @JsonProperty("vant_schema") JsonNode vantSchema,
        @JsonProperty("extracted_schema") BaobabExtractedSchemaContract extractedSchema,
        @JsonProperty("client_script") BaobabClientScriptDefinition clientScript) {
}

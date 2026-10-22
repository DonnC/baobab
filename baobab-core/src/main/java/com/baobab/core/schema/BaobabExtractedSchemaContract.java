package com.baobab.core.schema;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record BaobabExtractedSchemaContract(
        @JsonProperty("document_type") String documentType,
        @JsonProperty("resource_label") String resourceLabel,
        @JsonProperty("module") String module,
        @JsonProperty("table_name") String tableName,
        @JsonProperty("tenant_scoped") boolean tenantScoped,
        @JsonProperty("autoname") String autoname,
        @JsonProperty("track_changes") boolean trackChanges,
        @JsonProperty("user_cannot_create") boolean userCannotCreate,
        @JsonProperty("virtual_document") boolean virtualDocument,
        @JsonProperty("persistence_adapter") String persistenceAdapter,
        @JsonProperty("is_child_doctype") boolean isChildDoctype,
        @JsonProperty("fields") List<BaobabExtractedFieldContract> fields) {
}

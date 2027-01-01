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
        @JsonProperty("is_child_table") boolean isChildTable,
        @JsonProperty("single") boolean single,
        @JsonProperty("track_views") boolean trackViews,
        @JsonProperty("fields") List<BaobabExtractedFieldContract> fields,
        @JsonProperty("tree") com.baobab.core.metadata.BTreeSettings tree,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        @JsonProperty("indexes") List<com.baobab.core.metadata.BIndexDefinition> indexes,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
        @JsonProperty("submittable") boolean submittable) {

    public BaobabExtractedSchemaContract {
        indexes = indexes == null ? List.of() : List.copyOf(indexes);
    }

    public BaobabExtractedSchemaContract(String documentType, String resourceLabel, String module, String tableName,
                                         boolean tenantScoped, String autoname, boolean trackChanges,
                                         boolean userCannotCreate, boolean virtualDocument, String persistenceAdapter,
                                         boolean isChildTable, boolean single, boolean trackViews,
                                         List<BaobabExtractedFieldContract> fields, com.baobab.core.metadata.BTreeSettings tree,
                                         List<com.baobab.core.metadata.BIndexDefinition> indexes) {
        this(documentType, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, isChildTable, single, trackViews, fields, tree, indexes, false);
    }

    public BaobabExtractedSchemaContract(String documentType, String resourceLabel, String module, String tableName,
                                         boolean tenantScoped, String autoname, boolean trackChanges,
                                         boolean userCannotCreate, boolean virtualDocument, String persistenceAdapter,
                                         boolean isChildTable, boolean single, boolean trackViews,
                                         List<BaobabExtractedFieldContract> fields, com.baobab.core.metadata.BTreeSettings tree) {
        this(documentType, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, isChildTable, single, trackViews, fields, tree, null);
    }

    /** The same contract with {@code changed} fields, keeping its tree and indexes. */
    public BaobabExtractedSchemaContract withFields(List<BaobabExtractedFieldContract> changed) {
        return new BaobabExtractedSchemaContract(documentType, resourceLabel, module, tableName, tenantScoped, autoname,
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, isChildTable, single, trackViews,
                changed, tree, indexes, submittable);
    }

    public BaobabExtractedSchemaContract(String documentType, String resourceLabel, String module, String tableName,
                                         boolean tenantScoped, String autoname, boolean trackChanges,
                                         boolean userCannotCreate, boolean virtualDocument, String persistenceAdapter,
                                         boolean isChildTable, boolean single, boolean trackViews,
                                         List<BaobabExtractedFieldContract> fields) {
        this(documentType, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, isChildTable, single, trackViews, fields, null, null);
    }

    public BaobabExtractedSchemaContract(String documentType, String resourceLabel, String module, String tableName,
                                         boolean tenantScoped, String autoname, boolean trackChanges,
                                         boolean userCannotCreate, boolean virtualDocument, String persistenceAdapter,
                                         boolean isChildTable, List<BaobabExtractedFieldContract> fields) {
        this(documentType, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, isChildTable, false, false, fields);
    }

    public BaobabExtractedSchemaContract(String documentType, String resourceLabel, String module, String tableName,
                                         boolean tenantScoped, String autoname, boolean trackChanges,
                                         boolean userCannotCreate, boolean virtualDocument, String persistenceAdapter,
                                         boolean isChildTable, boolean single, List<BaobabExtractedFieldContract> fields) {
        this(documentType, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, isChildTable, single, false, fields);
    }
}

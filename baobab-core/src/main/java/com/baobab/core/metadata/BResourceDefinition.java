package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

public record BResourceDefinition(
        @JsonProperty("resource_name") String resourceName,
        @JsonProperty("resource_label") String resourceLabel,
        @JsonProperty("module") String module,
        @JsonProperty("table_name") String tableName,
        @JsonProperty("tenant_scoped") boolean tenantScoped,
        @JsonProperty("autoname") String autoname,
        @JsonProperty("track_changes") boolean trackChanges,
        @JsonProperty("user_cannot_create") boolean userCannotCreate,
        @JsonProperty("virtual_document") boolean virtualDocument,
        @JsonProperty("persistence_adapter") String persistenceAdapter,
        @JsonProperty("single") boolean single,
        @JsonProperty("track_views") boolean trackViews,
        @JsonProperty("fields") List<BFieldDefinition> fields,
        @JsonProperty("tree") BTreeSettings tree,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        @JsonProperty("indexes") List<BIndexDefinition> indexes) {
    /**
     * A single document type has one record per workspace, named after the type: settings, for example. Reading it
     * returns the saved record or a new one with default values; it cannot be created twice, renamed or deleted.
     */
    public BResourceDefinition {
        resourceName = requireText(resourceName, "resource_name");
        resourceLabel = requireText(resourceLabel, "resource_label");
        // A label left as the code name reads as words: LeaveRequest is shown as "Leave Request".
        if (resourceLabel.equals(resourceName)) resourceLabel = resourceName.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ");
        module = requireText(module, "module");
        tableName = requireText(tableName, "table_name");
        autoname = autoname == null ? null : autoname.trim();
        persistenceAdapter = persistenceAdapter == null || persistenceAdapter.isBlank() ? null : persistenceAdapter.trim();
        fields = List.copyOf(Objects.requireNonNull(fields, "fields must not be null"));

        Map<String, Long> duplicates = fields.stream()
                .collect(Collectors.groupingBy(BFieldDefinition::fieldname, Collectors.counting()));
        duplicates.forEach((name, count) -> {
            if (count > 1) {
                throw new BaobabConfigurationException("Duplicate fieldname detected: " + name);
            }
        });
        if (tree != null) {
            tree.check(resourceName, resourceLabel, fields);
        }
        indexes = BIndexDefinition.check(resourceName, indexes, fields);
    }

    public BResourceDefinition(
            String resourceName,
            String resourceLabel,
            String module,
            String tableName,
            boolean tenantScoped,
            String autoname,
            boolean trackChanges,
            boolean userCannotCreate,
            boolean virtualDocument,
            String persistenceAdapter,
            boolean single,
            boolean trackViews,
            List<BFieldDefinition> fields) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, single, trackViews, fields, null, null);
    }

    /** The same definition with these indexes over several fields; see {@link BIndexDefinition}. */
    public BResourceDefinition withIndexes(List<BIndexDefinition> declared) {
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname,
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, fields, tree, declared);
    }

    /** Whether records of this type form a tree; see {@link BTreeSettings}. */
    public boolean isTree() {
        return tree != null;
    }

    /** The same definition, as a tree with these settings, or not a tree when {@code settings} is null. */
    public BResourceDefinition withTree(BTreeSettings settings) {
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname,
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, fields, settings, indexes);
    }

    public BResourceDefinition(
            String resourceName,
            String resourceLabel,
            String module,
            String tableName,
            boolean tenantScoped,
            String autoname,
            boolean trackChanges,
            boolean userCannotCreate,
            boolean virtualDocument,
            String persistenceAdapter,
            List<BFieldDefinition> fields) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, false, false, fields);
    }

    public BResourceDefinition(
            String resourceName,
            String resourceLabel,
            String module,
            String tableName,
            boolean tenantScoped,
            String autoname,
            boolean trackChanges,
            boolean userCannotCreate,
            boolean virtualDocument,
            String persistenceAdapter,
            boolean single,
            List<BFieldDefinition> fields) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, single, false, fields);
    }

    /** The same definition, single or not. */
    public BResourceDefinition withSingle(boolean value) {
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname,
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, value, trackViews, fields, tree, indexes);
    }

    public BResourceDefinition(
            String resourceName,
            String resourceLabel,
            String module,
            String tableName,
            boolean tenantScoped,
            String autoname,
            List<BFieldDefinition> fields) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, false, false, false, null, fields);
    }

    public BResourceDefinition(
            String resourceName,
            String resourceLabel,
            String module,
            String tableName,
            boolean tenantScoped,
            String autoname,
            boolean trackChanges,
            List<BFieldDefinition> fields) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, false, false, null, fields);
    }

    public BResourceDefinition(
            String resourceName,
            String resourceLabel,
            String module,
            String tableName,
            boolean tenantScoped,
            String autoname,
            boolean trackChanges,
            boolean userCannotCreate,
            List<BFieldDefinition> fields) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate, false, null, fields);
    }

    public List<BFieldDefinition> physicalFields() {
        return fields.stream()
                .filter(field -> field.storage() == FieldStorage.PHYSICAL
                        || field.storage() == FieldStorage.SYSTEM
                        || field.fieldtype() == BFieldType.LINK)
                .toList();
    }

    public List<BFieldDefinition> jsonbFields() {
        return fields.stream()
                .filter(field -> field.storage() == FieldStorage.JSONB
                        && field.fieldtype() != BFieldType.LINK
                        && field.fieldtype() != BFieldType.TABLE)
                .toList();
    }

    public BFieldDefinition getRequiredField(String fieldname) {
        return fields.stream()
                .filter(field -> field.fieldname().equals(fieldname))
                .findFirst()
                .orElseThrow(() -> new BaobabConfigurationException("Unknown field: " + fieldname));
    }

    public Map<String, BFieldDefinition> fieldMap() {
        return fields.stream().collect(Collectors.toMap(BFieldDefinition::fieldname, Function.identity()));
    }

    @JsonProperty("core_document")
    public boolean coreDocument() {
        return "core".equalsIgnoreCase(module);
    }

    @JsonProperty("authoring_editable")
    public boolean authoringEditable() {
        return !coreDocument();
    }

    @JsonProperty("read_only")
    public boolean readOnly() {
        return coreDocument() && com.baobab.core.utils.BaobabConstants.Resources.SERVER_MANAGED.contains(resourceName);
    }

    /** Whether one record can be shared with a user or role: an app's own saved, tenant-owned records. */
    public boolean shareable() {
        return tenantScoped && !coreDocument() && !virtualDocument && !single && persistenceAdapter == null;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BaobabConfigurationException(fieldName + " must not be blank");
        }
        return value;
    }

    /** This definition with change and view tracking on. */
    public BResourceDefinition withTracking() {
        if (trackChanges && trackViews) return this;
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, true,
                userCannotCreate, virtualDocument, persistenceAdapter, single, true, fields, tree, indexes);
    }

    /** This definition with {@code field} added at the end, unless a field of that name is already there. */
    public BResourceDefinition withField(BFieldDefinition field) {
        if (fields.stream().anyMatch(existing -> existing.fieldname().equals(field.fieldname()))) return this;
        List<BFieldDefinition> more = new java.util.ArrayList<>(fields);
        more.add(field);
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges,
                userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, more, tree, indexes);
    }
}

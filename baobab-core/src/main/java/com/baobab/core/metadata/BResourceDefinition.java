package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @JsonProperty("indexes") List<BIndexDefinition> indexes,
        // Final documents: records go Draft -> Submitted -> Cancelled, and amend makes a new draft. See BaobabFinalDocuments.
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        @JsonProperty("submittable") boolean submittable) {
    /** The field holding the record an amended copy replaces. */
    public static final String AMENDED_FROM = "amended_from";
    /** The field holding why a record was cancelled. */
    public static final String CANCEL_REASON = "cancel_reason";

    /**
     * A single document type has one record per workspace, named after the type: settings, for example. Reading it
     * returns the saved record or a new one with default values; it cannot be created twice, renamed or deleted.
     */
    public BResourceDefinition {
        resourceName = requireText(resourceName, "resource_name");
        // A label left out, or left as the code name, reads as words: LeaveRequest is shown as "Leave Request".
        resourceLabel = resourceLabel == null || resourceLabel.isBlank() || resourceLabel.trim().equals(resourceName)
                ? words(resourceName) : resourceLabel.trim();
        module = requireText(module, "module");
        // Baobab names the table when none is given; definition files are held to that by BResourceFiles.check.
        // Every document's table is "tab" + its name; nothing chooses its own.
        String derived = tableFor(resourceName);
        if (tableName != null && !tableName.isBlank() && !tableName.trim().equals(derived)) {
            throw new BaobabConfigurationException(resourceName + ": table_name is chosen by Baobab (" + derived
                    + "); remove it from the definition.");
        }
        tableName = derived;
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
        if (submittable) {
            if (single) throw new BaobabConfigurationException(resourceLabel + " has one record, so it cannot be submitted.");
            if (virtualDocument) throw new BaobabConfigurationException(resourceLabel + " is not stored, so it cannot be submitted.");
            fields = withFinalFields(resourceName, fields);
        }
    }

    /** The original definition without the final-document settings; see the record's own components. */
    public BResourceDefinition(String resourceName, String resourceLabel, String module, String tableName,
                               boolean tenantScoped, String autoname, boolean trackChanges, boolean userCannotCreate,
                               boolean virtualDocument, String persistenceAdapter, boolean single, boolean trackViews,
                               List<BFieldDefinition> fields, BTreeSettings tree, List<BIndexDefinition> indexes) {
        this(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges, userCannotCreate,
                virtualDocument, persistenceAdapter, single, trackViews, fields, tree, indexes, false);
    }

    /** {@code fields} with the two fields every final document has, when a design left them out. */
    private static List<BFieldDefinition> withFinalFields(String resourceName, List<BFieldDefinition> fields) {
        Set<String> names = fields.stream().map(BFieldDefinition::fieldname).collect(Collectors.toSet());
        List<BFieldDefinition> all = new ArrayList<>(fields);
        if (!names.contains(AMENDED_FROM)) {
            all.add(new BFieldDefinition(AMENDED_FROM, AMENDED_FROM, "Amended From", BFieldType.LINK, FieldStorage.PHYSICAL,
                    false, null, true, false, resourceName, false, null, true));
        }
        if (!names.contains(CANCEL_REASON)) {
            all.add(new BFieldDefinition(CANCEL_REASON, CANCEL_REASON, "Cancel Reason", BFieldType.TEXT, FieldStorage.JSONB,
                    false, null, false, false, null, false, null, true));
        }
        return List.copyOf(all);
    }

    /** The same definition, as a final document or not. */
    public BResourceDefinition withSubmittable(boolean value) {
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges,
                userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, fields, tree, indexes, value);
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
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, fields, tree, declared,
                submittable);
    }

    /** Whether records of this type form a tree; see {@link BTreeSettings}. */
    public boolean isTree() {
        return tree != null;
    }

    /** The same definition, as a tree with these settings, or not a tree when {@code settings} is null. */
    public BResourceDefinition withTree(BTreeSettings settings) {
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname,
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, fields, settings, indexes,
                submittable);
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
                trackChanges, userCannotCreate, virtualDocument, persistenceAdapter, value, trackViews, fields, tree, indexes,
                submittable);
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
        return coreDocument() && BaobabConstants.Resources.SERVER_MANAGED.contains(resourceName);
    }

    /** Whether one record can be shared with a user or role: an app's own saved, tenant-owned records. */
    public boolean shareable() {
        return tenantScoped && !coreDocument() && !virtualDocument && !single && persistenceAdapter == null;
    }

    /** The table of a document type: {@code tab} and its name, as Baobab always makes it. */
    /**
     * The name a document type gets from what a person calls it: "Supplier payment" becomes {@code SupplierPayment}.
     * Capitals inside a word stay as typed ("RegBranch"); a word in capitals is read as a word ("HR policy" becomes
     * {@code HrPolicy}). A name that is already letters and digits is kept as it is. The label stays what was typed.
     */
    public static String nameFor(String label) {
        String text = label == null ? "" : label.trim();
        if (text.matches("[A-Za-z][A-Za-z0-9]*")) return text;
        StringBuilder name = new StringBuilder();
        for (String word : text.replaceAll("[^A-Za-z0-9 ]+", " ").trim().split("\\s+")) {
            if (word.isEmpty()) continue;
            name.append(Character.toUpperCase(word.charAt(0)))
                    .append(word.equals(word.toUpperCase(Locale.ROOT)) ? word.substring(1).toLowerCase(Locale.ROOT) : word.substring(1));
        }
        return name.toString();
    }

    public static String tableFor(String resourceName) {
        return "tab" + resourceName.replaceAll("[^A-Za-z0-9]", "");
    }

    /** A code name as words, the label when none is given: {@code SupplierPayment} is "Supplier Payment". */
    public static String words(String resourceName) {
        return resourceName.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ");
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
                userCannotCreate, virtualDocument, persistenceAdapter, single, true, fields, tree, indexes, submittable);
    }

    /** This definition with {@code field} added at the end, unless a field of that name is already there. */
    public BResourceDefinition withField(BFieldDefinition field) {
        if (fields.stream().anyMatch(existing -> existing.fieldname().equals(field.fieldname()))) return this;
        List<BFieldDefinition> more = new ArrayList<>(fields);
        more.add(field);
        return new BResourceDefinition(resourceName, resourceLabel, module, tableName, tenantScoped, autoname, trackChanges,
                userCannotCreate, virtualDocument, persistenceAdapter, single, trackViews, more, tree, indexes, submittable);
    }
}

package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A document type whose records form a tree: each record may sit under another record of the same type through
 * {@code parent_field}. The framework keeps each record's path and level, enforces the tree rules on every save and
 * offers the "descendant of" filter. Level names, types of units and totals belong to apps.
 *
 * @param parentField  Link field to the same document type; required
 * @param groupField   Check field; when set, only records with it ticked can have records under them
 * @param orderField   number field ordering records that share a parent; by title, then name, when not set
 * @param codeField    shown after the label in the tree, such as an account number
 * @param badgeField   shown as a small tag, such as an app's own type of unit
 * @param valueFields  up to {@value #MAX_VALUE_FIELDS} fields shown on the right of the tree, chosen by whoever sets it up
 * @param maxDepth     the most levels below a top record, 1 to {@value #MAX_DEPTH}
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record BTreeSettings(
        @JsonProperty("parent_field") String parentField,
        @JsonProperty("group_field") String groupField,
        @JsonProperty("order_field") String orderField,
        @JsonProperty("code_field") String codeField,
        @JsonProperty("badge_field") String badgeField,
        @JsonProperty("value_fields") List<String> valueFields,
        @JsonProperty("max_depth") Integer maxDepth) {

    public static final int MAX_DEPTH = 32;
    public static final int MAX_VALUE_FIELDS = 3;
    /** Hidden columns the framework keeps on a tree type's table: the ancestors' ids, root first, and the level. */
    public static final String PATH_COLUMN = "tree_path";
    public static final String DEPTH_COLUMN = "tree_depth";
    /** Room for {@value #MAX_DEPTH} ancestor ids of 36 characters with their separators. */
    public static final int PATH_LENGTH = 1200;

    public BTreeSettings {
        parentField = blankToNull(parentField);
        if (parentField == null) {
            throw new BaobabConfigurationException("A tree needs a parent field: a Link field to the same document type.");
        }
        groupField = blankToNull(groupField);
        orderField = blankToNull(orderField);
        codeField = blankToNull(codeField);
        badgeField = blankToNull(badgeField);
        valueFields = valueFields == null ? List.of()
                : valueFields.stream().map(BTreeSettings::blankToNull).filter(Objects::nonNull).distinct().toList();
        if (valueFields.size() > MAX_VALUE_FIELDS) {
            throw new BaobabConfigurationException("A tree shows at most " + MAX_VALUE_FIELDS + " value fields.");
        }
        if (maxDepth != null && (maxDepth < 1 || maxDepth > MAX_DEPTH)) {
            throw new BaobabConfigurationException("A tree's levels must be between 1 and " + MAX_DEPTH + ".");
        }
    }

    public static BTreeSettings of(String parentField) {
        return new BTreeSettings(parentField, null, null, null, null, List.of(), null);
    }

    /**
     * The column records sharing a parent are ordered by: the order field, else the field records are named after,
     * else the name; only a field with its own column, so an index can serve the order.
     */
    public static String childOrderColumn(BResourceDefinition definition) {
        BTreeSettings tree = definition.tree();
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        for (String candidate : new String[]{tree.orderField(), autoname.startsWith("field:") ? autoname.substring(6).trim() : null}) {
            if (candidate == null) continue;
            BFieldDefinition field = definition.fields().stream().filter(f -> f.fieldname().equals(candidate)).findFirst().orElse(null);
            if (field != null && (field.storage() == FieldStorage.PHYSICAL || field.storage() == FieldStorage.SYSTEM)) return candidate;
        }
        return "name";
    }

    /** The most levels below a top record. */
    public int depthLimit() {
        return maxDepth == null ? MAX_DEPTH : maxDepth;
    }

    private static final Set<BFieldType> NUMBERS = Set.of(BFieldType.INT, BFieldType.FLOAT, BFieldType.CURRENCY);

    /** Refuses settings that name missing fields or fields of the wrong kind for {@code definition}. */
    public void check(BResourceDefinition definition) {
        check(definition.resourceName(), definition.resourceLabel(), definition.fields());
    }

    /** Refuses settings that name missing fields or fields of the wrong kind for a document with these fields. */
    public void check(String resourceName, String resourceLabel, List<BFieldDefinition> fields) {
        Fields definition = new Fields(resourceLabel, fields);
        BFieldDefinition parent = field(definition, parentField, "parent field");
        if (parent.fieldtype() != BFieldType.LINK || !resourceName.equals(parent.options())) {
            throw new BaobabConfigurationException(resourceLabel + ": the tree's parent field "
                    + parent.label() + " must be a Link to " + resourceLabel + ".");
        }
        if (groupField != null && field(definition, groupField, "group field").fieldtype() != BFieldType.BOOLEAN) {
            throw new BaobabConfigurationException(definition.resourceLabel() + ": the tree's group field must be a Check field.");
        }
        if (orderField != null && !NUMBERS.contains(field(definition, orderField, "order field").fieldtype())) {
            throw new BaobabConfigurationException(definition.resourceLabel() + ": the tree's order field must be a number field.");
        }
        if (codeField != null) field(definition, codeField, "code field");
        if (badgeField != null) field(definition, badgeField, "badge field");
        for (String value : valueFields) {
            BFieldDefinition field = field(definition, value, "value field");
            if (field.fieldtype() == BFieldType.TABLE || field.fieldtype() == BFieldType.SECRET) {
                throw new BaobabConfigurationException(definition.resourceLabel() + ": " + field.label()
                        + " cannot be shown in the tree.");
            }
        }
    }

    private record Fields(String resourceLabel, List<BFieldDefinition> fields) {
    }

    private static BFieldDefinition field(Fields definition, String fieldname, String role) {
        return definition.fields().stream().filter(field -> field.fieldname().equals(fieldname)).findFirst()
                .orElseThrow(() -> new BaobabConfigurationException(definition.resourceLabel() + ": the tree's " + role
                        + " " + fieldname + " is not a field of the document."));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

package com.baobab.core.metadata;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;

public record BFieldDefinition(
        @JsonProperty("field_id") String fieldId,
        @JsonProperty("fieldname") String fieldname,
        @JsonProperty("label") String label,
        @JsonProperty("fieldtype") BFieldType fieldtype,
        @JsonProperty("storage") FieldStorage storage,
        @JsonProperty("required") boolean required,
        @JsonProperty("default_value") Object defaultValue,
        @JsonProperty("indexed") boolean indexed,
        @JsonProperty("in_list_view") boolean inListView,
        @JsonProperty("options") String options,
        // No two records of a tenant may hold the same non-empty value; see DocumentService and schema sync.
        @JsonProperty("unique") boolean unique,
        // "link_field.fieldname": filled from the linked record; see FetchFrom.
        @JsonProperty("fetch_from") String fetchFrom,
        // Left out when a record is copied; see DocumentCopy.
        @JsonProperty("no_copy") boolean noCopy,
        // Float and Currency: decimal places kept, 0 to 9; null keeps 2. Sizes the column, see BaobabGeneratorService.
        @JsonProperty("precision") Integer precision) {
    /** Decimal places kept when none are set. */
    public static final int DEFAULT_PRECISION = 2;
    public static final int MAX_PRECISION = 9;

    public BFieldDefinition {
        fieldId = requireText(fieldId, "field_id");
        fieldname = requireText(fieldname, "fieldname");
        label = requireText(label, "label");
        Objects.requireNonNull(fieldtype, "fieldtype must not be null");
        Objects.requireNonNull(storage, "storage must not be null");
        if (precision != null && (precision < 0 || precision > MAX_PRECISION)) {
            throw new IllegalArgumentException("Decimals of " + fieldname + " must be from 0 to " + MAX_PRECISION + ".");
        }
    }

    public BFieldDefinition(String fieldId, String fieldname, String label, BFieldType fieldtype, FieldStorage storage,
                            boolean required, Object defaultValue, boolean indexed, boolean inListView, String options,
                            boolean unique, String fetchFrom, boolean noCopy) {
        this(fieldId, fieldname, label, fieldtype, storage, required, defaultValue, indexed, inListView, options, unique,
                fetchFrom, noCopy, null);
    }

    /** Decimal places a Float or Currency value keeps. */
    public int decimals() {
        return precision == null ? DEFAULT_PRECISION : precision;
    }

    public BFieldDefinition(
            String fieldId,
            String fieldname,
            String label,
            BFieldType fieldtype,
            FieldStorage storage,
            boolean required,
            Object defaultValue,
            boolean indexed,
            boolean inListView) {
        this(fieldId, fieldname, label, fieldtype, storage, required, defaultValue, indexed, inListView, null, false, null);
    }

    public BFieldDefinition(
            String fieldId,
            String fieldname,
            String label,
            BFieldType fieldtype,
            FieldStorage storage,
            boolean required,
            Object defaultValue,
            boolean indexed,
            boolean inListView,
            String options) {
        this(fieldId, fieldname, label, fieldtype, storage, required, defaultValue, indexed, inListView, options, false, null);
    }

    public BFieldDefinition(
            String fieldId,
            String fieldname,
            String label,
            BFieldType fieldtype,
            FieldStorage storage,
            boolean required,
            Object defaultValue,
            boolean indexed,
            boolean inListView,
            String options,
            boolean unique) {
        this(fieldId, fieldname, label, fieldtype, storage, required, defaultValue, indexed, inListView, options, unique, null);
    }

    public BFieldDefinition(
            String fieldId,
            String fieldname,
            String label,
            BFieldType fieldtype,
            FieldStorage storage,
            boolean required,
            Object defaultValue,
            boolean indexed,
            boolean inListView,
            String options,
            boolean unique,
            String fetchFrom) {
        this(fieldId, fieldname, label, fieldtype, storage, required, defaultValue, indexed, inListView, options, unique, fetchFrom, false);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}

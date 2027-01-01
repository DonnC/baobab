package com.baobab.core.schema;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonAlias;
import java.util.Map;

public record BaobabExtractedFieldContract(
        @JsonProperty("field_id") String fieldId,
        @JsonProperty("fieldname") String fieldname,
        @JsonProperty("label") String label,
        @JsonProperty("fieldtype") String fieldtype,
        @JsonProperty("required") @JsonAlias("mandatory") boolean required,
        @JsonProperty("default_value") @JsonAlias("default") Object defaultValue,
        @JsonProperty("indexed") @JsonAlias("index") boolean indexed,
        @JsonProperty("in_list_view") boolean inListView,
        @JsonProperty("unique") boolean unique,
        @JsonProperty("virtual") boolean virtual,
        @JsonProperty("options") String options,
        @JsonProperty("fetch_from") String fetchFrom,
        @JsonProperty("no_copy") boolean noCopy,
        @JsonProperty("precision") Integer precision,
        @JsonProperty("link_filters") Map<String, Object> linkFilters) {

    public BaobabExtractedFieldContract(String fieldId, String fieldname, String label, String fieldtype, boolean required,
            Object defaultValue, boolean indexed, boolean inListView, boolean unique, boolean virtual, String options,
            String fetchFrom, boolean noCopy, Integer precision) {
        this(fieldId, fieldname, label, fieldtype, required, defaultValue, indexed, inListView, unique, virtual, options, fetchFrom, noCopy, precision, null);
    }

    public BaobabExtractedFieldContract(String fieldId, String fieldname, String label, String fieldtype, boolean required,
            Object defaultValue, boolean indexed, boolean inListView, boolean unique, boolean virtual, String options,
            String fetchFrom, boolean noCopy) {
        this(fieldId, fieldname, label, fieldtype, required, defaultValue, indexed, inListView, unique, virtual, options, fetchFrom, noCopy, null);
    }

    public BaobabExtractedFieldContract(String fieldId, String fieldname, String label, String fieldtype, boolean required,
            Object defaultValue, boolean indexed, boolean inListView, boolean unique, boolean virtual, String options) {
        this(fieldId, fieldname, label, fieldtype, required, defaultValue, indexed, inListView, unique, virtual, options, null, false);
    }

    /** The same field, not required. */
    public BaobabExtractedFieldContract optional() {
        return new BaobabExtractedFieldContract(fieldId, fieldname, label, fieldtype, false, defaultValue, indexed, inListView,
                unique, virtual, options, fetchFrom, noCopy, precision, linkFilters);
    }
}

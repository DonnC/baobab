package com.baobab.core.schema;

import com.fasterxml.jackson.annotation.JsonProperty;

public record BaobabExtractedFieldContract(
        @JsonProperty("field_id") String fieldId,
        @JsonProperty("fieldname") String fieldname,
        @JsonProperty("label") String label,
        @JsonProperty("fieldtype") String fieldtype,
        @JsonProperty("required") boolean required,
        @JsonProperty("default_value") Object defaultValue,
        @JsonProperty("indexed") boolean indexed,
        @JsonProperty("in_list_view") boolean inListView,
        @JsonProperty("unique") boolean unique,
        @JsonProperty("virtual") boolean virtual,
        @JsonProperty("options") String options) {
}

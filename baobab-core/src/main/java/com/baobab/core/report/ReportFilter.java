package com.baobab.core.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One field a person fills in before a report runs, such as From date or Branch, shown with the usual form fields.
 *
 * @param fieldname    the value's name: {@code :from_date} in an SQL report, the key an app report reads
 * @param label        what the person sees
 * @param fieldtype    a form field type: {@code Data}, {@code Date}, {@code Link}, {@code Select}, {@code Int}, {@code Float}, {@code Check}
 * @param options      the linked document type for a Link; the choices, one per line, for a Select
 * @param required     the report doesn't run without it
 * @param defaultValue filled in at first; {@code @today}, {@code @today-30} and {@code @me} work as in list filters
 * @param field        for a Query report: the field or link path the value filters, such as {@code customer.region};
 *                     the fieldname when empty
 * @param operator     for a Query report: how it compares, {@code =} when empty ({@code >=} for a From date and so on)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportFilter(@JsonProperty("fieldname") @com.fasterxml.jackson.annotation.JsonAlias("fn") String fieldname,
        @JsonProperty("label") String label,
        @JsonProperty("fieldtype") @com.fasterxml.jackson.annotation.JsonAlias({"ft", "type"}) String fieldtype, @JsonProperty("options") String options,
        @JsonProperty("required") boolean required, @JsonProperty("default") Object defaultValue,
        @JsonProperty("field") String field, @JsonProperty("operator") @com.fasterxml.jackson.annotation.JsonAlias("op") String operator) {

    public static ReportFilter of(String fieldname, String label, String fieldtype) {
        return new ReportFilter(fieldname, label, fieldtype, null, false, null, null, null);
    }

    public ReportFilter options(String value) {
        return new ReportFilter(fieldname, label, fieldtype, value, required, defaultValue, field, operator);
    }

    public ReportFilter asRequired() {
        return new ReportFilter(fieldname, label, fieldtype, options, true, defaultValue, field, operator);
    }

    public ReportFilter defaultValue(Object value) {
        return new ReportFilter(fieldname, label, fieldtype, options, required, value, field, operator);
    }

    /** For a Query report: filter {@code target} (a field or link path) with {@code comparison}, such as {@code >=}. */
    public ReportFilter filters(String target, String comparison) {
        return new ReportFilter(fieldname, label, fieldtype, options, required, defaultValue, target, comparison);
    }
}

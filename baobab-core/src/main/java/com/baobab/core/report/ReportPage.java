package com.baobab.core.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * One page of a report's rows: the column names in order, the rows, and, when known, how many rows the whole report
 * has and its totals over every row (not just this page).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportPage(@JsonProperty("columns") List<String> columns, @JsonProperty("rows") List<Map<String, Object>> rows,
        @JsonProperty("total") Long total, @JsonProperty("totals") Map<String, Object> totals) {
    public ReportPage {
        columns = columns == null ? List.of() : List.copyOf(columns);
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    /** Rows without a known total, the columns taken from the first row. */
    public static ReportPage of(List<Map<String, Object>> rows) {
        return new ReportPage(rows.isEmpty() ? List.of() : List.copyOf(rows.get(0).keySet()), rows, null, null);
    }
}

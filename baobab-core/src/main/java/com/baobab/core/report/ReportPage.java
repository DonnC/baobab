package com.baobab.core.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * One page of a report's rows: the column names in order, the rows, and what is known about the rest:
 * <ul>
 *   <li>{@code total}: how many rows the whole report has, when it was counted (usually on the first page only);</li>
 *   <li>{@code totals}: totals over every row, not just this page, when the report has them;</li>
 *   <li>{@code more}: whether rows follow this page, known without counting;</li>
 *   <li>{@code labels}: a heading for each column people read, such as {@code "Assigned to"} for {@code assigned_to}.</li>
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportPage(@JsonProperty("columns") List<String> columns, @JsonProperty("rows") List<Map<String, Object>> rows,
        @JsonProperty("total") Long total, @JsonProperty("totals") Map<String, Object> totals,
        @JsonProperty("more") Boolean more, @JsonProperty("labels") Map<String, String> labels) {
    public ReportPage {
        columns = columns == null ? List.of() : List.copyOf(columns);
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    public ReportPage(List<String> columns, List<Map<String, Object>> rows, Long total, Map<String, Object> totals) {
        this(columns, rows, total, totals, null, null);
    }

    /** Rows without a known total, the columns taken from the first row. */
    public static ReportPage of(List<Map<String, Object>> rows) {
        return new ReportPage(rows.isEmpty() ? List.of() : List.copyOf(rows.get(0).keySet()), rows, null, null);
    }

    /** The same page, saying whether rows follow it. */
    public ReportPage withMore(boolean more) {
        return new ReportPage(columns, rows, total, totals, more, labels);
    }

    /** The same page with column headings. */
    public ReportPage withLabels(Map<String, String> labels) {
        return new ReportPage(columns, rows, total, totals, more, labels);
    }

    /** The heading of a column: its label, or its name written as words ({@code assigned_to} reads "Assigned to"). */
    public static String heading(String column, Map<String, String> labels) {
        String label = labels == null ? null : labels.get(column);
        if (label != null && !label.isBlank()) return label;
        String words = column.replace('.', ' ').replace('_', ' ').trim();
        return words.isEmpty() ? column : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}

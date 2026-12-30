package com.baobab.server.report;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.ReportFilter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** A Report record read into what running it needs: its source and, for each source, what it asks for. */
record ReportDefinition(String name, String title, String source, String documentType, String appReport,
        QueryPart query, String sql, List<ReportFilter> filters, boolean enabled, String description) {

    static final String QUERY = "Query";
    static final String SQL = "SQL";
    static final String APP = "App";
    static final int MAX_FILTERS = 20;
    private static final Pattern NAME = Pattern.compile("[a-z_][a-z0-9_]{0,39}");
    private static final Set<String> FILTER_TYPES = Set.of("Data", "Date", "Datetime", "Link", "Select", "Int", "Float",
            "Currency", "Check");

    /** A Query report's columns, groups, order and fixed filters, as written in its Columns field. */
    @JsonIgnoreProperties(ignoreUnknown = false)
    record QueryPart(@JsonProperty("columns") @com.fasterxml.jackson.annotation.JsonAlias("cols") List<BaobabQuery.Column> columns,
            @JsonProperty("group_by") @com.fasterxml.jackson.annotation.JsonAlias("group") List<String> groupBy,
            @JsonProperty("order_by") @com.fasterxml.jackson.annotation.JsonAlias("order") List<BaobabQuery.Order> orderBy, @JsonProperty("filters") JsonNode filters) {
    }

    static ReportDefinition of(BaobabDocument report, ObjectMapper json) {
        String source = text(report.fieldValue("source"));
        if (source.isEmpty()) source = QUERY;
        QueryPart query = null;
        if (QUERY.equals(source)) {
            String written = text(report.fieldValue("query"));
            try {
                query = written.isEmpty() ? new QueryPart(null, null, null, null) : json.readValue(written, QueryPart.class);
            } catch (JacksonException wrong) {
                throw new BaobabValidationException("Columns, groups and order: " + firstLine(wrong.getOriginalMessage())
                        + ". Write {\"columns\": [...], \"group_by\": [...], \"order_by\": [...], \"filters\": [...]}.");
            }
        }
        List<ReportFilter> filters = APP.equals(source) ? List.of() : filters(text(report.fieldValue("filters")), json);
        return new ReportDefinition(report.getName(), text(report.fieldValue("title")), source, text(report.fieldValue("document_type")),
                text(report.fieldValue("app_report")), query, text(report.fieldValue("sql")), filters,
                !"false".equals(text(report.fieldValue("enabled"))) && !"0".equals(text(report.fieldValue("enabled"))),
                text(report.fieldValue("description")));
    }

    static List<ReportFilter> filters(String written, ObjectMapper json) {
        if (written.isEmpty()) return List.of();
        List<ReportFilter> filters;
        try {
            filters = json.readValue(written, new TypeReference<List<ReportFilter>>() { });
        } catch (JacksonException wrong) {
            throw new BaobabValidationException("Filters to fill in: " + firstLine(wrong.getOriginalMessage())
                    + ". Write a list such as [{\"fieldname\": \"from_date\", \"label\": \"From\", \"fieldtype\": \"Date\"}].");
        }
        if (filters.size() > MAX_FILTERS) throw new BaobabValidationException("A report has at most " + MAX_FILTERS + " filters to fill in.");
        List<String> seen = new ArrayList<>();
        for (ReportFilter filter : filters) {
            if (filter.fieldname() == null || !NAME.matcher(filter.fieldname()).matches()) {
                throw new BaobabValidationException("Filters to fill in: \"" + filter.fieldname() + "\" must be lowercase letters, digits and _.");
            }
            if (seen.contains(filter.fieldname())) throw new BaobabValidationException("Filters to fill in: \"" + filter.fieldname() + "\" appears twice.");
            seen.add(filter.fieldname());
            if (filter.fieldtype() == null || !FILTER_TYPES.contains(filter.fieldtype())) {
                throw new BaobabValidationException("Filters to fill in: " + filter.fieldname() + "'s fieldtype must be one of "
                        + String.join(", ", FILTER_TYPES.stream().sorted().toList()) + ".");
            }
            if ("Link".equals(filter.fieldtype()) && (filter.options() == null || filter.options().isBlank())) {
                throw new BaobabValidationException("Filters to fill in: " + filter.fieldname() + " is a Link, so options must name its document.");
            }
        }
        return List.copyOf(filters);
    }

    /** The fixed filters a Query report always applies, beside those a person fills in. */
    List<FilterCriterion> fixed(java.util.function.BiFunction<String, String, List<FilterCriterion>> parse) {
        if (query == null || query.filters() == null || query.filters().isNull()) return List.of();
        return parse.apply(documentType, query.filters().toString());
    }

    static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String firstLine(String message) {
        if (message == null) return "it is not valid JSON";
        int end = message.indexOf('\n');
        return end < 0 ? message : message.substring(0, end);
    }
}

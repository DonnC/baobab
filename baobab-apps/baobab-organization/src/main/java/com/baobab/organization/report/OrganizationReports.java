package com.baobab.organization.report;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.organization.directory.OrganizationDirectory;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * What the Organization app's reports share: the "On" and "Unit" filters, and assignments current on a day. Reads go
 * through {@link Baobab#query(String)}, so the person running a report sees only the assignments and units they may read.
 */
final class OrganizationReports {

    static final String ASSIGNMENT = "Assignment";
    static final String UNIT = "OrganizationUnit";

    private OrganizationReports() {
    }

    /** The day a report looks at; today when left out. */
    static ReportFilter on() {
        return ReportFilter.of("on", "On", "Date").defaultValue("@today");
    }

    /** A unit, with every unit below it. */
    static ReportFilter unit() {
        return ReportFilter.of("unit", "Unit and below", "Link").options(UNIT);
    }

    static LocalDate day(Map<String, Object> filters) {
        Object value = filters.get("on");
        return value == null || value.toString().isBlank() ? LocalDate.now() : LocalDate.parse(value.toString().trim());
    }

    /** Assignments current on the report's day, within its unit when one is chosen. */
    static BaobabQuery current(OrganizationDirectory directory, Map<String, Object> filters) {
        BaobabQuery query = Baobab.query(ASSIGNMENT);
        OrganizationDirectory.currentOn(day(filters)).forEach(query::where);
        within(directory, query, "unit", filters);
        return query;
    }

    /** Limits {@code field} (a Link to a unit) to the chosen unit and the units below it. */
    static void within(OrganizationDirectory directory, BaobabQuery query, String field, Map<String, Object> filters) {
        Object unit = filters.get("unit");
        if (unit != null && !unit.toString().isBlank()) {
            query.where(new FilterCriterion(field, SqlFilterOperator.DESCENDANT_OF_OR_SELF, directory.unitId(unit.toString())));
        }
    }

    /** One page of {@code query}, asking for one row more to tell whether another page follows; counted on the first page only. */
    static ReportPage page(BaobabQuery query, List<String> columns, Map<String, String> labels, int offset, int limit) {
        long total = offset == 0 ? query.total() : -1;
        List<Map<String, Object>> rows = query.offset(offset).limit(limit + 1).rows();
        boolean more = rows.size() > limit;
        if (more) rows = rows.subList(0, limit);
        return new ReportPage(columns, rows, total < 0 ? null : total, null).withMore(more).withLabels(labels);
    }
}

package com.baobab.organization.report;

import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.BaobabReportSource;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.organization.directory.OrganizationDirectory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** How many people each unit has on a day, counted in the database, largest first. */
@Component
public class PeoplePerUnitReport implements BaobabReportSource {

    private static final List<String> COLUMNS = List.of("unit", "code", "people", "assignments");
    private static final Map<String, String> LABELS = Map.of("people", "People", "assignments", "Assignments");

    private final OrganizationDirectory directory;

    public PeoplePerUnitReport(OrganizationDirectory directory) {
        this.directory = directory;
    }

    @Override
    public String key() {
        return "organization.people-per-unit";
    }

    @Override
    public String title() {
        return "People per unit";
    }

    @Override
    public List<ReportFilter> filters() {
        return List.of(OrganizationReports.on(), OrganizationReports.unit());
    }

    @Override
    public ReportPage page(Map<String, Object> filters, int offset, int limit) {
        return OrganizationReports.page(query(filters), COLUMNS, LABELS, offset, limit);
    }

    @Override
    public long stream(Map<String, Object> filters, Consumer<Map<String, Object>> row) {
        return query(filters).stream(row);
    }

    private BaobabQuery query(Map<String, Object> filters) {
        return OrganizationReports.current(directory, filters)
                .formula("unit", "unit.unit_name").formula("code", "unit.code")
                .countDistinct("person", "people").count("assignments")
                .groupBy("unit", "code").orderBy("people", true);
    }
}

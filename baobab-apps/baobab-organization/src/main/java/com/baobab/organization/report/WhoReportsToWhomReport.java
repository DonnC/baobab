package com.baobab.organization.report;

import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.BaobabReportSource;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.organization.directory.OrganizationDirectory;
import java.util.Optional;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Each person's primary assignment and who they report to, found as approvals and escalations find it
 * ({@link OrganizationDirectory#superiorOf}): Reports To on the assignment, else the unit's manager or the nearest one
 * above, else Reports To on the user. A few reads a person, so a page of 50 costs a few hundred small reads.
 */
@Component
public class WhoReportsToWhomReport implements BaobabReportSource {

    private static final List<String> COLUMNS = List.of("person", "unit", "responsibility", "reports_to", "found_by");
    private static final Map<String, String> LABELS = Map.of("reports_to", "Reports to", "found_by", "Found by");

    private final OrganizationDirectory directory;

    public WhoReportsToWhomReport(OrganizationDirectory directory) {
        this.directory = directory;
    }

    @Override
    public String key() {
        return "organization.who-reports-to-whom";
    }

    @Override
    public String title() {
        return "Who reports to whom";
    }

    @Override
    public List<ReportFilter> filters() {
        return List.of(OrganizationReports.unit());
    }

    @Override
    public ReportPage page(Map<String, Object> filters, int offset, int limit) {
        ReportPage page = OrganizationReports.page(query(filters), COLUMNS, LABELS, offset, limit);
        List<Map<String, Object>> rows = new ArrayList<>(page.rows().size());
        for (Map<String, Object> row : page.rows()) {
            Map<String, Object> filled = new LinkedHashMap<>(row);
            Object email = row.get("person");
            (email == null ? Optional.<OrganizationDirectory.Superior>empty() : directory.superiorOf(email.toString())).ifPresentOrElse(superior -> {
                filled.put("reports_to", superior.email());
                filled.put("found_by", superior.how());
            }, () -> {
                filled.put("reports_to", null);
                filled.put("found_by", "Nobody found");
            });
            rows.add(filled);
        }
        return new ReportPage(COLUMNS, rows, page.total(), null).withMore(Boolean.TRUE.equals(page.more())).withLabels(LABELS);
    }

    private BaobabQuery query(Map<String, Object> filters) {
        BaobabQuery query = OrganizationReports.current(directory, Map.of("unit", filters.getOrDefault("unit", "")))
                .where("is_primary", "=", true)
                .formula("person", "person.email").formula("unit", "unit.unit_name")
                .formula("responsibility", "responsibility.responsibility_name");
        return query.orderBy("unit").orderBy("person");
    }
}

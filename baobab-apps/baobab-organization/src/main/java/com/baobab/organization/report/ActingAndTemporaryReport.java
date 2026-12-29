package com.baobab.organization.report;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.BaobabReportSource;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.organization.directory.OrganizationDirectory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Who is acting somewhere or holds an assignment with an end date, on a day: soonest to end first. */
@Component
public class ActingAndTemporaryReport implements BaobabReportSource {

    private static final List<String> COLUMNS = List.of("person", "unit", "responsibility", "acting", "from", "until");
    private static final Map<String, String> LABELS = Map.of("acting", "Acting", "from", "From", "until", "Until");

    private final OrganizationDirectory directory;

    public ActingAndTemporaryReport(OrganizationDirectory directory) {
        this.directory = directory;
    }

    @Override
    public String key() {
        return "organization.acting-and-temporary";
    }

    @Override
    public String title() {
        return "Acting and temporary assignments";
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
                .where(FilterCriterion.anyOf(List.of(new FilterCriterion("is_acting", SqlFilterOperator.EQ, true)),
                        List.of(new FilterCriterion("to_date", SqlFilterOperator.NE, null))))
                .formula("person", "person.email").formula("unit", "unit.unit_name")
                .formula("responsibility", "responsibility.responsibility_name")
                .formula("acting", "is_acting").formula("from", "from_date").formula("until", "to_date")
                .orderBy("until");
    }
}

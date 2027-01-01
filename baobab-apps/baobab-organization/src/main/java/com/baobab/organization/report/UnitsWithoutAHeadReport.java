package com.baobab.organization.report;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.report.BaobabReportSource;
import com.baobab.core.report.ReportFilter;
import com.baobab.core.report.ReportPage;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.directory.OrganizationSettingsCache;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Active units where nobody holds a responsibility that leads a unit (such as Manager) on a day. It reads units 500
 * at a time with one query for their heads each time, so a later page reads the units before it again: fine for
 * thousands of units, and an export reads them all once.
 */
@Component
public class UnitsWithoutAHeadReport implements BaobabReportSource {

    private static final List<String> COLUMNS = List.of("unit", "code", "unit_type", "parent");
    private static final Map<String, String> LABELS = Map.of("unit_type", "Unit type", "parent", "Parent unit");
    private static final int CHUNK = 500;

    private final OrganizationDirectory directory;
    private final OrganizationSettingsCache settings;

    public UnitsWithoutAHeadReport(OrganizationDirectory directory, OrganizationSettingsCache settings) {
        this.directory = directory;
        this.settings = settings;
    }

    @Override
    public String key() {
        return "organization.units-without-a-head";
    }

    @Override
    public String title() {
        return "Units without a head";
    }

    @Override
    public List<ReportFilter> filters() {
        return List.of(OrganizationReports.on(), OrganizationReports.unit());
    }

    @Override
    public ReportPage page(Map<String, Object> filters, int offset, int limit) {
        List<Map<String, Object>> rows = new ArrayList<>();
        int[] skipped = {0};
        scan(filters, row -> {
            if (skipped[0] < offset) skipped[0]++;
            else rows.add(row);
        }, offset + limit + 1);
        boolean another = rows.size() > limit;
        if (rows.size() > limit) rows.subList(limit, rows.size()).clear();
        return new ReportPage(COLUMNS, rows, null, null).withMore(another).withLabels(LABELS);
    }

    @Override
    public long stream(Map<String, Object> filters, Consumer<Map<String, Object>> row) {
        long[] count = {0};
        scan(filters, found -> {
            count[0]++;
            row.accept(found);
        }, Integer.MAX_VALUE);
        return count[0];
    }

    /** Hands each unit without a head to {@code found}, stopping once {@code wanted} were found. */
    private void scan(Map<String, Object> filters, Consumer<Map<String, Object>> found, int wanted) {
        List<UUID> leads = settings.leadIds();
        int seen = 0;
        for (int page = 1; ; page++) {
            List<Map<String, Object>> units = units(filters).page(page, CHUNK).rows();
            if (units.isEmpty()) return;
            Set<String> headed = headed(units, leads, filters);
            for (Map<String, Object> unit : units) {
                if (headed.contains(String.valueOf(unit.get("id")))) continue;
                Map<String, Object> row = new LinkedHashMap<>(unit);
                row.remove("id");
                found.accept(row);
                if (++seen >= wanted) return;
            }
            if (units.size() < CHUNK) return;
        }
    }

    private BaobabQuery units(Map<String, Object> filters) {
        BaobabQuery query = Baobab.query(OrganizationReports.UNIT).where("is_active", "=", true)
                .select("id").formula("unit", "unit_name").formula("code", "code")
                .formula("unit_type", "unit_type.unit_type_name").formula("parent", "parent_unit.unit_name");
        OrganizationReports.within(directory, query, "id", filters);
        return query.orderBy("unit");
    }

    /** Ids of the units in {@code units} that have someone leading them on the report's day. */
    private Set<String> headed(List<Map<String, Object>> units, List<UUID> leads, Map<String, Object> filters) {
        Set<String> headed = new HashSet<>();
        if (leads.isEmpty()) return headed;
        List<Object> ids = units.stream().map(unit -> unit.get("id")).filter(Objects::nonNull).toList();
        BaobabQuery query = Baobab.query(OrganizationReports.ASSIGNMENT);
        OrganizationDirectory.currentOn(OrganizationReports.day(filters)).forEach(query::where);
        query.where(new FilterCriterion("unit", SqlFilterOperator.IN, ids))
                .where(new FilterCriterion("responsibility", SqlFilterOperator.IN, leads))
                .select("unit").groupBy("unit").limit(CHUNK)
                .rows().forEach(row -> headed.add(String.valueOf(row.get("unit"))));
        return headed;
    }
}

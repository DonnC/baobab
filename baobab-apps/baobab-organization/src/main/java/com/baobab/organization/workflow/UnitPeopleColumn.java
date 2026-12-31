package com.baobab.organization.workflow;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.tree.BaobabTreeColumn;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.organization.directory.OrganizationDirectory;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The unit tree's People column: current assignments in each unit on screen, counted in one query. */
@Component
public class UnitPeopleColumn implements BaobabTreeColumn {

    private final org.springframework.beans.factory.ObjectProvider<com.baobab.organization.access.OrganizationRecordScope> scope;

    public UnitPeopleColumn(org.springframework.beans.factory.ObjectProvider<com.baobab.organization.access.OrganizationRecordScope> scope) {
        this.scope = scope;
    }

    @Override
    public String documentType() {
        return OrganizationDirectory.UNIT;
    }

    @Override
    public String key() {
        return "people";
    }

    @Override
    public String label() {
        return "People";
    }

    /** Only people who may read assignments see how many each unit has. */
    @Override
    public String listDocumentType() {
        return OrganizationDirectory.ASSIGNMENT;
    }

    @Override
    public String listField() {
        return "unit";
    }

    /** The list shows the people the number counts: assignments current today. */
    @Override
    public List<List<Object>> listFilters() {
        return CURRENT;
    }

    /** Current today, as list filters; the same rule as {@link OrganizationDirectory#currentOn}. */
    public static final List<List<Object>> CURRENT = List.of(List.of("from_date", "<=", "@today"), List.of("to_date", "empty or >", "@today"));

    @Override
    public boolean visible() {
        return Baobab.can(OrganizationDirectory.ASSIGNMENT, "READ");
    }

    @Override
    public Map<String, Object> values(List<String> ids) {
        // Only units whose assignments the person may see are counted: a count is a read too.
        com.baobab.organization.access.OrganizationRecordScope limits = scope.getObject();
        List<UUID> units = ids.stream().map(BaobabUuidUtils::parseUuid).flatMap(java.util.Optional::stream)
                .filter(unit -> limits.allowsUnit(OrganizationDirectory.ASSIGNMENT, unit)).toList();
        if (units.isEmpty()) return Map.of();
        List<FilterCriterion> filters = new ArrayList<>(OrganizationDirectory.currentOn(LocalDate.now()));
        filters.add(new FilterCriterion("unit", SqlFilterOperator.IN, units));
        Map<String, Object> values = new LinkedHashMap<>();
        Baobab.db().countBy(Baobab.meta().getRequired(OrganizationDirectory.ASSIGNMENT), filters, "unit")
                .forEach((unit, count) -> values.put(String.valueOf(unit), count));
        return values;
    }
}

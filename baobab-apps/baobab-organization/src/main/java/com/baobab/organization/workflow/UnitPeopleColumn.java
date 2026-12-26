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

    @Override
    public boolean visible() {
        return Baobab.can(OrganizationDirectory.ASSIGNMENT, "READ");
    }

    @Override
    public Map<String, Object> values(List<String> ids) {
        List<UUID> units = ids.stream().map(BaobabUuidUtils::parseUuid).flatMap(java.util.Optional::stream).toList();
        if (units.isEmpty()) return Map.of();
        List<FilterCriterion> filters = new ArrayList<>(OrganizationDirectory.currentOn(LocalDate.now()));
        filters.add(new FilterCriterion("unit", SqlFilterOperator.IN, units));
        Map<String, Object> values = new LinkedHashMap<>();
        Baobab.db().countBy(Baobab.meta().getRequired(OrganizationDirectory.ASSIGNMENT), filters, "unit")
                .forEach((unit, count) -> values.put(String.valueOf(unit), count));
        return values;
    }
}

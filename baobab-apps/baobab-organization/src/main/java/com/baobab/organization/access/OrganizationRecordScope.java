package com.baobab.organization.access;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.organization.directory.OrganizationSettingsCache;
import com.baobab.organization.workflow.UnitPeople;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Records by unit: for each document type Organization Settings marks, people see only records of their own units
 * (and of units below them when the row says so). Roles listed under "See every unit" see everything; someone with
 * no current unit sees none of those records. One condition per unit the person has, so the cost follows the person,
 * not the size of the organization; "below" uses the unit tree's path index in one subquery.
 */
@Component
public class OrganizationRecordScope implements BaobabRecordScope {
    private static final String NOTHING = "00000000-0000-0000-0000-000000000000";

    private final OrganizationSettingsCache settings;
    private final UnitPeople people;

    public OrganizationRecordScope(OrganizationSettingsCache settings, UnitPeople people) {
        this.settings = settings;
        this.people = people;
    }

    @Override
    public List<FilterCriterion> conditions(String documentType) {
        OrganizationSettingsCache.UnitField rule = settings.limitedTypes().get(documentType);
        if (rule == null) return List.of();
        TenantExecution user = TenantContext.current().orElse(null);
        if (user == null || user.systemMode() || user.userId() == null) return List.of();
        Set<String> everyUnit = settings.everyUnitRoles();
        if (user.roles().stream().anyMatch(everyUnit::contains)) return List.of();
        Set<UUID> mine = people.unitsOf(user.userId());
        if (mine.isEmpty()) return List.of(new FilterCriterion(rule.field(), SqlFilterOperator.EQ, UUID.fromString(NOTHING)));
        if (!rule.includeBelow()) return List.of(new FilterCriterion(rule.field(), SqlFilterOperator.IN, List.copyOf(mine)));
        List<List<FilterCriterion>> groups = new ArrayList<>();
        for (UUID unit : mine) groups.add(List.of(new FilterCriterion(rule.field(), SqlFilterOperator.DESCENDANT_OF_OR_SELF, unit.toString())));
        if (groups.size() == 1) return groups.get(0);
        @SuppressWarnings("unchecked")
        List<FilterCriterion>[] array = groups.toArray(new List[0]);
        return List.of(FilterCriterion.anyOf(array));
    }
}

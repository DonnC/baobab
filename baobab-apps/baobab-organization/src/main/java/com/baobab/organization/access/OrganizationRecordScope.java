package com.baobab.organization.access;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.organization.directory.OrganizationSettingsCache;
import com.baobab.organization.workflow.UnitPeople;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Records by unit: for each document type Organization Settings marks, people see only records of their own units
 * (and of units below them when the row says so). Roles listed under "See every unit" see everything; someone with
 * no current unit sees none of those records; System Managers see every unit. "Below" becomes the list of unit ids the
 * person covers (at most 2,000, cached with their units), which the record's unit field index serves directly; someone
 * covering more is limited with one tree subquery per unit they hold.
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
        if (user.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER) || user.roles().stream().anyMatch(everyUnit::contains)) {
            return List.of();
        }
        Set<UUID> mine = people.unitsOf(user.userId());
        if (mine.isEmpty()) return List.of(new FilterCriterion(rule.field(), SqlFilterOperator.EQ, UUID.fromString(NOTHING)));
        if (!rule.includeBelow()) return List.of(new FilterCriterion(rule.field(), SqlFilterOperator.IN, List.copyOf(mine)));
        // Below their units: the unit ids themselves when there are not too many, which the field's index serves directly.
        Optional<List<UUID>> covered = people.coveredUnits(user.userId());
        if (covered.isPresent()) return List.of(new FilterCriterion(rule.field(), SqlFilterOperator.IN, covered.get()));
        List<List<FilterCriterion>> groups = new ArrayList<>();
        for (UUID unit : mine) groups.add(List.of(new FilterCriterion(rule.field(), SqlFilterOperator.DESCENDANT_OF_OR_SELF, unit.toString())));
        if (groups.size() == 1) return groups.get(0);
        @SuppressWarnings("unchecked")
        List<FilterCriterion>[] array = groups.toArray(new List[0]);
        return List.of(FilterCriterion.anyOf(array));
    }

    /**
     * Whether the current person may put a record of {@code documentType} in {@code unit}, judged by the units they
     * have before this save. Assignment needs this before its save: a new assignment changes its holder's own units,
     * so a check after the save would let someone grant themselves any unit.
     */
    public boolean allowsUnit(String documentType, UUID unit) {
        OrganizationSettingsCache.UnitField rule = settings.limitedTypes().get(documentType);
        if (rule == null) return true;
        TenantExecution user = TenantContext.current().orElse(null);
        if (user == null || user.systemMode() || user.userId() == null) return true;
        if (user.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER) || user.roles().stream().anyMatch(settings.everyUnitRoles()::contains)) {
            return true;
        }
        if (unit == null) return false;
        Set<UUID> mine = people.unitsOf(user.userId());
        if (mine.isEmpty()) return false;
        if (!rule.includeBelow()) return mine.contains(unit);
        return people.lineOf(unit).stream().anyMatch(mine::contains);
    }

    /** The field holding the unit on {@code documentType}, when its records are limited by unit. */
    public Optional<String> limitedField(String documentType) {
        return Optional.ofNullable(settings.limitedTypes().get(documentType)).map(OrganizationSettingsCache.UnitField::field);
    }

    private static final ThreadLocal<UUID> PREAPPROVED = new ThreadLocal<>();

    /**
     * Runs {@code work} with {@code unit} judged once, up front, by the units the person has now: a transfer ends their
     * old assignment before it adds the new one, and in between they would have no unit left to judge by.
     */
    public <T> T withUnitJudgedNow(String documentType, UUID unit, Supplier<T> work) {
        if (!allowsUnit(documentType, unit)) {
            throw new BaobabPermissionDeniedException("You can only assign people to units you work with.");
        }
        UUID before = PREAPPROVED.get();
        PREAPPROVED.set(unit);
        try {
            return work.get();
        } finally {
            if (before == null) PREAPPROVED.remove(); else PREAPPROVED.set(before);
        }
    }

    /** Whether {@code unit} was judged up front for the work running now. */
    public boolean preapproved(UUID unit) {
        return unit != null && unit.equals(PREAPPROVED.get());
    }
}

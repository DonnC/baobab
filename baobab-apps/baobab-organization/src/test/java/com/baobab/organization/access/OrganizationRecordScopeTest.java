package com.baobab.organization.access;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.organization.directory.OrganizationSettingsCache;
import com.baobab.organization.workflow.UnitPeople;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrganizationRecordScopeTest {
    private static final UUID HARARE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID GWERU = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final OrganizationSettingsCache settings = mock(OrganizationSettingsCache.class);
    private final UnitPeople people = mock(UnitPeople.class);
    private final OrganizationRecordScope scope = new OrganizationRecordScope(settings, people);

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private void signedIn(String email, String... roles) {
        TenantContext.setCurrent(new TenantExecution("default", email, Set.of(roles), false));
    }

    @Test
    void typesNotMarkedAreLeftAlone() {
        when(settings.limitedTypes()).thenReturn(Map.of());
        signedIn("teller@example.org");
        assertThat(scope.conditions("Loan")).isEmpty();
    }

    @Test
    void peopleSeeTheirUnitsAndUnitsBelowThem() {
        when(settings.limitedTypes()).thenReturn(Map.of("Loan", new OrganizationSettingsCache.UnitField("Loan", "branch", true, true)));
        when(settings.everyUnitRoles()).thenReturn(Set.of("Auditor"));
        when(people.unitsOf("manager@example.org")).thenReturn(Set.of(HARARE));
        signedIn("manager@example.org", "Loan Officer");

        assertThat(scope.conditions("Loan"))
                .containsExactly(new FilterCriterion("branch", SqlFilterOperator.DESCENDANT_OF_OR_SELF, HARARE.toString()));
    }

    @Test
    void belowUsesTheUnitIdsTheyCoverAndSystemManagersSeeAll() {
        when(settings.limitedTypes()).thenReturn(Map.of("Loan", new OrganizationSettingsCache.UnitField("Loan", "branch", true, true)));
        when(settings.everyUnitRoles()).thenReturn(Set.of());
        when(people.unitsOf("manager@example.org")).thenReturn(Set.of(HARARE));
        when(people.coveredUnits("manager@example.org")).thenReturn(Optional.of(List.of(HARARE, GWERU)));
        signedIn("manager@example.org", "Loan Officer");
        assertThat(scope.conditions("Loan")).containsExactly(new FilterCriterion("branch", SqlFilterOperator.IN, List.of(HARARE, GWERU)));

        signedIn("admin@example.org", "System Manager");
        assertThat(scope.conditions("Loan")).isEmpty();
    }

    @Test
    void withoutBelowOnlyTheirOwnUnitsAndEveryUnitRolesSeeAll() {
        when(settings.limitedTypes()).thenReturn(Map.of("Loan", new OrganizationSettingsCache.UnitField("Loan", "branch", true, false)));
        when(settings.everyUnitRoles()).thenReturn(Set.of("Auditor"));
        when(people.unitsOf("teller@example.org")).thenReturn(Set.of(GWERU));
        signedIn("teller@example.org", "Teller");
        assertThat(scope.conditions("Loan")).containsExactly(new FilterCriterion("branch", SqlFilterOperator.IN, List.of(GWERU)));

        signedIn("auditor@example.org", "Auditor");
        assertThat(scope.conditions("Loan")).isEmpty();
    }

    @Test
    void someoneWithoutAUnitSeesNone() {
        when(settings.limitedTypes()).thenReturn(Map.of("Loan", new OrganizationSettingsCache.UnitField("Loan", "branch", true, true)));
        when(settings.everyUnitRoles()).thenReturn(Set.of());
        when(people.unitsOf("new@example.org")).thenReturn(Set.of());
        signedIn("new@example.org", "Teller");
        assertThat(scope.conditions("Loan")).hasSize(1).first().extracting(FilterCriterion::operator).isEqualTo(SqlFilterOperator.EQ);
    }
}

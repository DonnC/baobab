package com.baobab.organization.workflow;

import com.baobab.core.workflow.WorkflowTeams;
import com.baobab.organization.directory.OrganizationDirectory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Who a superior may hand a waiting approval to: someone who reports to them, or anyone in their units and the units
 * below. A superior covering more units than can be listed is limited to their direct reports.
 */
@Component
@Order(100)
public class OrganizationTeams implements WorkflowTeams {
    private final OrganizationDirectory directory;
    private final UnitPeople people;

    public OrganizationTeams(OrganizationDirectory directory, UnitPeople people) {
        this.directory = directory;
        this.people = people;
    }

    @Override
    public boolean inTeam(String superior, String person) {
        if (directory.superiorOf(person).map(found -> found.email().equals(superior)).orElse(false)) return true;
        List<UUID> covered = people.coveredUnits(superior).orElse(List.of());
        if (covered.isEmpty()) return false;
        Set<UUID> theirs = new HashSet<>(people.unitsOf(person));
        theirs.retainAll(covered);
        return !theirs.isEmpty();
    }
}

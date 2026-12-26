package com.baobab.organization.rules;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.organization.directory.OrganizationDirectory;
import com.baobab.organization.document.Assignment;
import com.baobab.organization.document.Responsibility;
import com.baobab.organization.service.AssignmentService;
import com.baobab.organization.service.ResponsibilityService;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Rules every Assignment save follows, from Desk, REST, imports or Java:
 * it ends after it starts; nobody reports to themselves; a person has one primary assignment at a time; a
 * responsibility held by one person is held by one regular and at most one acting person per unit at a time.
 * Each check is one bounded read on the Assignment indexes, and only runs when a field it depends on changed.
 */
@Component
public class AssignmentRules {
    private final AssignmentService assignments;
    private final ResponsibilityService responsibilities;

    public AssignmentRules(AssignmentService assignments, ResponsibilityService responsibilities) {
        this.assignments = assignments;
        this.responsibilities = responsibilities;
    }

    @BaobabHook(resource = "Assignment", event = HookEvent.BEFORE_SAVE)
    public void check(Assignment assignment, HookContext context) {
        if (assignment.getFromDate() == null) assignment.setFromDate(LocalDate.now());
        if (assignment.getToDate() != null && !assignment.getToDate().isAfter(assignment.getFromDate())) {
            throw new BaobabValidationException("To Date must be after From Date.");
        }
        if (assignment.getReportsTo() != null && assignment.getReportsTo().equals(assignment.getPerson())) {
            throw new BaobabValidationException("A person can't report to themselves.");
        }
        boolean timing = context.oldDocument() == null || context.hasChanged("from_date") || context.hasChanged("to_date");
        if (Boolean.TRUE.equals(assignment.getIsPrimary()) && (timing || context.hasChanged("is_primary") || context.hasChanged("person"))) {
            List<FilterCriterion> filters = overlapping(assignment);
            filters.add(new FilterCriterion("person", SqlFilterOperator.EQ, assignment.getPerson()));
            filters.add(new FilterCriterion("is_primary", SqlFilterOperator.EQ, true));
            if (!assignments.getList(OrganizationDirectory.ASSIGNMENT, filters, 1, 0).isEmpty()) {
                throw new BaobabValidationException("This person already has a primary assignment for these dates. End it first, or untick Primary.");
            }
        }
        if (assignment.getResponsibility() != null && (timing || context.hasChanged("responsibility")
                || context.hasChanged("unit") || context.hasChanged("is_acting"))) {
            Responsibility duty = responsibilities.getList("Responsibility",
                    List.of(new FilterCriterion("id", SqlFilterOperator.EQ, assignment.getResponsibility())), 1, 0)
                    .stream().findFirst().orElse(null);
            if (duty != null && Boolean.TRUE.equals(duty.getOneHolder())) {
                List<FilterCriterion> filters = overlapping(assignment);
                filters.add(new FilterCriterion("unit", SqlFilterOperator.EQ, assignment.getUnit()));
                filters.add(new FilterCriterion("responsibility", SqlFilterOperator.EQ, assignment.getResponsibility()));
                filters.add(new FilterCriterion("is_acting", SqlFilterOperator.EQ, Boolean.TRUE.equals(assignment.getIsActing())));
                if (!assignments.getList(OrganizationDirectory.ASSIGNMENT, filters, 1, 0).isEmpty()) {
                    throw new BaobabValidationException(duty.getResponsibilityName() + " is held by one person per unit, and this unit already has "
                            + (Boolean.TRUE.equals(assignment.getIsActing()) ? "an acting " : "a ") + duty.getResponsibilityName().toLowerCase()
                            + " for these dates. End that assignment first" + (Boolean.TRUE.equals(assignment.getIsActing()) ? "." : ", or tick Acting."));
                }
            }
        }
    }

    /** Other assignments whose dates overlap this one's. */
    private static List<FilterCriterion> overlapping(Assignment assignment) {
        List<FilterCriterion> filters = new ArrayList<>();
        if (assignment.getId() != null) filters.add(new FilterCriterion("id", SqlFilterOperator.NE, assignment.getId()));
        if (assignment.getToDate() != null) filters.add(new FilterCriterion("from_date", SqlFilterOperator.LT, assignment.getToDate()));
        filters.add(FilterCriterion.anyOf(List.of(new FilterCriterion("to_date", SqlFilterOperator.EQ, null)),
                List.of(new FilterCriterion("to_date", SqlFilterOperator.GT, assignment.getFromDate()))));
        return filters;
    }
}

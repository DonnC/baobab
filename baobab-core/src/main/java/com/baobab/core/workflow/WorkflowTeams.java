package com.baobab.core.workflow;

/**
 * Who a superior may hand someone's waiting approval to, for review states with {@code "reassign_by": "superiors"}.
 * Baobab's own allows the people who report to the superior (by {@link WorkflowSuperiors}); an app, such as an
 * organization app, can declare its own bean, for example the people in the units the superior leads.
 */
public interface WorkflowTeams {
    /** Whether {@code superior} may give work to {@code person}. Both are emails. */
    boolean inTeam(String superior, String person);
}

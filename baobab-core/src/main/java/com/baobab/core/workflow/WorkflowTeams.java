package com.baobab.core.workflow;

import java.util.List;

/**
 * Who a superior may hand someone's waiting approval to, for review states with {@code "reassign_by": "superiors"}.
 * Baobab's own allows the people who report to the superior (by {@link WorkflowSuperiors}); an app, such as an
 * organization app, can declare its own bean, for example the people in the units the superior leads.
 */
public interface WorkflowTeams {
    /** Whether {@code superior} may give work to {@code person}. Both are emails. */
    boolean inTeam(String superior, String person);

    /**
     * Up to {@code limit} people the superior may give work to, by email, for the Reassign list. Baobab filters them to
     * active users and by the search. Return an empty list when the team can't be listed: Baobab then offers the
     * people who report to the superior, and {@link #inTeam} still decides.
     */
    default List<String> members(String superior, int limit) {
        return List.of();
    }
}

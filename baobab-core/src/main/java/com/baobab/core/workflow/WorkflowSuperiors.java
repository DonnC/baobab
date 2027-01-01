package com.baobab.core.workflow;

import java.util.Optional;

/**
 * Who a person reports to, for approvers such as {@code {"manager": "maker"}}. Baobab's own reads the user's Reports To
 * field; an app, such as an organization app with branches, can declare its own bean to decide it instead.
 */
public interface WorkflowSuperiors {
    /** The email of the person's superior, or empty when they have none. */
    Optional<String> superiorOf(String email);
}

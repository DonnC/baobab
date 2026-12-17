package com.baobab.core.security;

import org.jspecify.annotations.NullMarked;
import com.baobab.core.persistence.FilterCriterion;

import java.util.List;

/**
 * Which records of a document the current user may reach, supplied by an app as a Spring bean.
 * Role permissions answer "may this user read Task?"; a record scope answers "which Tasks?":
 * one branch, one school, the user's own clients.
 *
 * <p>Conditions are ordinary filters ({@code EQ}, {@code IN}, ...), and every scope's conditions
 * must hold. For records that several groups of people see, return one {@link FilterCriterion#anyOf}
 * condition. They are added to list queries and link pickers, so pages and counts stay right,
 * and checked before a single record is read, changed or deleted. A record outside the scope
 * answers 404, and a save that would move a record out of the scope is refused.</p>
 *
 * <p>Scopes apply to the document API and {@code Baobab.get}; work running as the framework,
 * and document services called from code, are not scoped.</p>
 */
@NullMarked
public interface BaobabRecordScope {

    /** Conditions for the current user ({@code Baobab.user()}); empty when they see every record. */
    List<FilterCriterion> conditions(String documentType);

    /**
     * Whether a record shared with a user may be reached although these conditions exclude it. False by default, so
     * a scope is a boundary that sharing never crosses (a branch, a school). Return true where the scope only says
     * which records are someone's own work, and a colleague may be given one more.
     */
    default boolean shareable(String documentType) {
        return false;
    }
}

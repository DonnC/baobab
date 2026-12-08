package com.baobab.core.security;

import java.util.Map;
import java.util.Set;

/**
 * Field-level rules an app supplies as a Spring bean, for the current user
 * ({@code Baobab.user()}, {@code Baobab.can(...)}). Every policy applies, in bean order.
 *
 * <p>Role permissions decide which documents a user reaches; a field policy decides what
 * they see and may change inside one. Form scripts can hide or mask a field too, but only
 * on screen: the value still reaches the browser. A policy runs on the server, so it does not.</p>
 */
public interface BaobabFieldPolicy {

    /** Opt out only when response filtering depends solely on type/field names, never record values. */
    default boolean requiresFullRecord() { return true; }

    /**
     * Adjusts a document before it leaves the server through the API or a link picker:
     * remove a key to hide it, or replace its value to mask it. Child-table rows are lists
     * of maps under their field name.
     */
    default void beforeResponse(String documentType, Map<String, Object> document) {
    }

    /**
     * Fields the current user may not set. Values sent for them on create or update are
     * ignored, so a masked value that comes back from a form never overwrites the real one.
     */
    default Set<String> protectedFields(String documentType) {
        return Set.of();
    }

    /**
     * Fields the current user may not see, which lists therefore will not filter or sort by for them.
     * Fields {@link #beforeResponse} removes or masks for every record are found without this; list
     * here the ones it hides only for some records.
     */
    default Set<String> hiddenFields(String documentType) {
        return Set.of();
    }
}

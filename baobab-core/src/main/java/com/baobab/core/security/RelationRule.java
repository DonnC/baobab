package com.baobab.core.security;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What one relation may do with a record, such as a reviewer of a purchase request. Holding it always lets the
 * person open the record; {@code can} names what more they may do at any stage, and {@code at} replaces that for
 * the stages it names, by workflow state name or kind ({@code draft}, {@code review}, {@code corrections},
 * {@code final}). A name wins over a kind, so one state can differ from the others of its kind.
 *
 * @param name  the relation, as granted with {@link RecordGrant#as}
 * @param label how people see it, such as Reviewer
 * @param can   actions at any stage the rules do not name
 * @param at    actions by state name or kind, in lower case; an empty list means nothing more there
 */
public record RelationRule(String name, String label, Set<String> can, Map<String, Set<String>> at) {
    public RelationRule {
        can = Set.copyOf(can);
        at = Map.copyOf(at);
    }

    /** The actions at this stage: the state's own rule, else its kind's, else {@code can}. */
    public Set<String> actions(String state, String kind) {
        Set<String> byState = state == null ? null : at.get(state.trim().toLowerCase(Locale.ROOT));
        if (byState != null) return byState;
        Set<String> byKind = kind == null ? null : at.get(kind.trim().toLowerCase(Locale.ROOT));
        return byKind != null ? byKind : can;
    }

    /** Whether this relation may do {@code action} at some stage, so a list of records can be offered at all. */
    public boolean mayEver(String action) {
        return can.contains(action) || at.values().stream().anyMatch(actions -> actions.contains(action));
    }
}

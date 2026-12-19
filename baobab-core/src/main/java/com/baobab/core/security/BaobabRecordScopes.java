package com.baobab.core.security;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Combines every {@link BaobabRecordScope} an app registers; does nothing when there are none. */
@Component
public class BaobabRecordScopes {

    private final List<BaobabRecordScope> scopes;

    public BaobabRecordScopes(ObjectProvider<BaobabRecordScope> scopes) {
        this.scopes = scopes.orderedStream().toList();
    }

    public List<FilterCriterion> conditions(String documentType) {
        return conditions(documentType, scope -> true);
    }

    /** Conditions of scopes that a share does, or does not, reach past. */
    List<FilterCriterion> conditions(String documentType, boolean shareable) {
        return conditions(documentType, scope -> scope.shareable(documentType) == shareable);
    }

    private List<FilterCriterion> conditions(String documentType, Predicate<BaobabRecordScope> selected) {
        if (scopes.isEmpty() || TenantContext.current().map(TenantExecution::systemMode).orElse(false)) {
            return List.of();
        }
        List<FilterCriterion> conditions = new ArrayList<>();
        scopes.stream().filter(selected).forEach(scope -> conditions.addAll(scope.conditions(documentType)));
        conditions.forEach(condition -> requireComplete(condition, documentType));
        return conditions;
    }

    /**
     * A scope with nothing to compare (a user without a branch, say) must show nothing, never the records where the
     * field is empty. The same holds in every group of an "any of", where an empty group would show every record.
     */
    private static void requireComplete(FilterCriterion condition, String documentType) {
        if (condition.operator() == SqlFilterOperator.ANY_OF) {
            for (List<FilterCriterion> group : condition.groups()) {
                if (group.isEmpty()) {
                    throw new IllegalStateException("A record scope returned an empty group for " + documentType
                            + ", which would show every record; leave the group out instead.");
                }
                group.forEach(nested -> requireComplete(nested, documentType));
            }
        } else if (condition.value() == null) {
            throw new IllegalStateException("A record scope returned no value for " + documentType + "."
                    + condition.field() + "; return a value that matches nothing instead.");
        }
    }
}

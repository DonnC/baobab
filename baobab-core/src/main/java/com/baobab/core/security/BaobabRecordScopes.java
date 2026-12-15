package com.baobab.core.security;

import com.baobab.core.persistence.FilterCriterion;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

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
        for (FilterCriterion condition : conditions) {
            if (condition.value() == null) {
                // A scope with nothing to compare (a user without a branch, say) must show nothing, never
                // the records where the field is empty.
                throw new IllegalStateException("A record scope returned no value for " + documentType + "."
                        + condition.field() + "; return a value that matches nothing instead.");
            }
        }
        return conditions;
    }

    /** Whether field values, such as a record about to be saved, meet every condition. */
    public static boolean matches(List<FilterCriterion> conditions, Map<String, Object> values) {
        return conditions.stream().allMatch(condition -> matches(condition, values));
    }

    private static boolean matches(FilterCriterion condition, Map<String, Object> values) {
        if (condition.operator() == com.baobab.core.persistence.SqlFilterOperator.ANY_OF) {
            return condition.groups().stream().anyMatch(group -> matches(group, values));
        }
        Object actual = values.get(condition.field());
        Object expected = condition.value();
        return switch (condition.operator()) {
            case EQ -> same(actual, expected);
            case NE -> expected == null ? actual != null : !same(actual, expected);
            case IN -> (expected instanceof Collection<?> options ? options : List.of(expected)).stream()
                    .anyMatch(option -> same(actual, option));
            case LIKE, ILIKE -> actual != null && Pattern.compile(
                    Pattern.quote(expected.toString()).replace("%", "\\E.*\\Q").replace("_", "\\E.\\Q"),
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(actual.toString()).matches();
            case GT -> compare(actual, expected) > 0;
            case GTE -> compare(actual, expected) >= 0;
            case LT -> actual != null && compare(actual, expected) < 0;
            case LTE -> actual != null && compare(actual, expected) <= 0;
            case ANY_OF, IN_RECORDS -> throw new UnsupportedOperationException(condition.operator() + " needs the database");
        };
    }

    private static boolean same(Object actual, Object expected) {
        return actual != null && (Objects.equals(actual, expected) || actual.toString().equals(expected.toString()));
    }

    private static int compare(Object actual, Object expected) {
        if (actual == null) {
            return -1;
        }
        try {
            return new BigDecimal(actual.toString()).compareTo(new BigDecimal(expected.toString()));
        } catch (NumberFormatException notNumbers) {
            return actual.toString().compareTo(expected.toString());
        }
    }
}

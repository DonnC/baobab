package com.baobab.core.persistence;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** One condition on a field. A null value is allowed only with {@code EQ} (not set) and {@code NE} (set). */
public record FilterCriterion(String field, SqlFilterOperator operator, Object value) {
    public FilterCriterion {
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("field must not be blank");
        }
        Objects.requireNonNull(operator, "operator must not be null");
        if (value == null && operator != SqlFilterOperator.EQ && operator != SqlFilterOperator.NE) {
            throw new NullPointerException("value must not be null");
        }
    }

    /** Holds when every condition of at least one group holds. An empty group always holds; no groups match nothing. */
    @SafeVarargs
    public static FilterCriterion anyOf(List<FilterCriterion>... groups) {
        return new FilterCriterion("*", SqlFilterOperator.ANY_OF, Arrays.stream(groups).map(List::copyOf).toList());
    }

    /** The groups of an {@link SqlFilterOperator#ANY_OF} condition. */
    @SuppressWarnings("unchecked")
    public List<List<FilterCriterion>> groups() {
        return (List<List<FilterCriterion>>) value;
    }
}


package com.baobab.core.persistence;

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
}


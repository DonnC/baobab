package com.baobab.core.persistence;

import java.util.Objects;

public record FilterCriterion(String field, SqlFilterOperator operator, Object value) {
    public FilterCriterion {
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("field must not be blank");
        }
        Objects.requireNonNull(operator, "operator must not be null");
        Objects.requireNonNull(value, "value must not be null");
    }
}


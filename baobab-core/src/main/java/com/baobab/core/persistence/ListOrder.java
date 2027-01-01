package com.baobab.core.persistence;

import java.util.Objects;

/**
 * How a list is sorted: by one of the document's own fields or its system columns ({@code name},
 * {@code modified_at}...). Ties fall back to the most recently changed first, then to the id, so every record has one place; empty values sort last. Unknown fields are refused.
 */
public record ListOrder(String field, boolean descending) {

    public ListOrder {
        Objects.requireNonNull(field, "field must not be null");
        field = field.trim();
        if (field.isEmpty()) {
            throw new IllegalArgumentException("field must not be blank");
        }
    }

    public static ListOrder ascending(String field) {
        return new ListOrder(field, false);
    }

    public static ListOrder descending(String field) {
        return new ListOrder(field, true);
    }
}

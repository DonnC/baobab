package com.baobab.core.persistence;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public enum SqlFilterOperator {
    EQ("="),
    /** Not equal; with no value, the field is set. Records where the field is empty also count as not equal. */
    NE("<>"),
    LIKE("LIKE"),
    /** {@code LIKE} ignoring case, on every database. */
    ILIKE("LIKE"),
    GT(">"),
    GTE(">="),
    LT("<"),
    LTE("<="),
    /** The value is a collection; an empty one matches nothing. */
    IN("IN"),
    /** Any of several groups of conditions holds; see {@link FilterCriterion#anyOf}. Built in code, never from a request. */
    ANY_OF("OR"),
    /** The value is among another document's; see {@link RecordSelection}. Built in code, never from a request. */
    IN_RECORDS("IN"),
    /**
     * Among the newest records of the type, at most the number given (an {@link Integer}): the list reads those rows
     * first through the newest-first index and applies its other conditions to them alone, for searches too short for
     * a trigram index. Top level only; built in code, never from a request.
     */
    RECENT("IN"),
    /** Records under the record named (or with the id) given, at any level, in a tree document type. */
    DESCENDANT_OF("LIKE"),
    /** The same, and that record itself. */
    DESCENDANT_OF_OR_SELF("LIKE");

    private final String sqlSymbol;

    SqlFilterOperator(String sqlSymbol) {
        this.sqlSymbol = sqlSymbol;
    }

    public String sqlSymbol() {
        return sqlSymbol;
    }

    /** {@code expression} compared with {@code value}, binding the value into {@code parameters}. */
    public String predicate(String expression, Object value, List<Object> parameters) {
        if (this == ANY_OF || this == IN_RECORDS || this == DESCENDANT_OF || this == DESCENDANT_OF_OR_SELF) {
            throw new IllegalArgumentException(this + " is planned as part of a document list");
        }
        if (this == EQ && value == null) {
            // "= NULL" matches nothing in SQL; equal to nothing means the value is not set.
            return expression + " IS NULL";
        }
        if (this == NE) {
            if (value == null) {
                return expression + " IS NOT NULL";
            }
            parameters.add(value);
            return "(" + expression + " IS NULL OR " + expression + " <> ?)";
        }
        if (this == ILIKE) {
            parameters.add(value == null ? null : value.toString().toLowerCase(Locale.ROOT));
            return "LOWER(" + expression + ") LIKE ?";
        }
        if (this != IN) {
            parameters.add(value);
            return expression + " " + sqlSymbol + " ?";
        }
        Collection<?> values = value instanceof Collection<?> collection ? collection : List.of(value);
        if (values.isEmpty()) {
            return "1 = 0";
        }
        parameters.addAll(values);
        return expression + " IN (" + String.join(", ", Collections.nCopies(values.size(), "?")) + ")";
    }
}


package com.baobab.core.persistence;

import java.util.List;

/**
 * The records of {@code documentType} that meet {@code filters}, and the {@code field} of theirs to compare with: the
 * value of an {@link SqlFilterOperator#IN_RECORDS} condition. It is read inside the list query itself and within the
 * caller's tenant, so a page and its count stay right without collecting ids first.
 */
public record RecordSelection(String documentType, String field, List<FilterCriterion> filters) {
    public RecordSelection {
        if (documentType == null || documentType.isBlank() || field == null || field.isBlank()) {
            throw new IllegalArgumentException("A record selection needs a document type and a field");
        }
        filters = List.copyOf(filters);
    }
}

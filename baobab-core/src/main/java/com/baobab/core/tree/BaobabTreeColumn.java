package com.baobab.core.tree;

import java.util.List;
import java.util.Map;

/**
 * An extra column an app adds to a tree view, computed for the rows on screen only: for example the number of people
 * in each unit, or a total of amounts under each account. Declare it as a Spring bean.
 *
 * <p>The tree view asks once per page of rows, with at most 200 ids the person may read. Answer in one or two
 * queries for the whole list (see {@code BaobabDB.countBy}), never one per row, and return only what the current
 * person may see: check their permission on any other document type you read.</p>
 */
public interface BaobabTreeColumn {

    /** The tree document type this column belongs to. */
    String documentType();

    /** A stable key for the column, unique for its document type. */
    String key();

    /** The column heading. */
    String label();

    /** Whether the current person sees this column at all. True by default. */
    default boolean visible() {
        return true;
    }

    /** Values for these record ids, keyed by id. Ids left out show as blank. */
    Map<String, Object> values(List<String> ids);

    /**
     * The document type whose list a value opens, filtered to that row, such as {@code Assignment}. None by default, so
     * values are plain text. Desk links a value only when the person may read this type.
     */
    default String listDocumentType() {
        return null;
    }

    /** The Link field on {@link #listDocumentType()} that points at the row, such as {@code unit}. */
    default String listField() {
        return null;
    }

    /**
     * More list filters, as {@code [field, operator, value]}, so the list matches what the value counts, such as only
     * current assignments: {@code List.of(List.of("to_date", "empty or >", "@today"))}.
     */
    default List<List<Object>> listFilters() {
        return List.of();
    }
}

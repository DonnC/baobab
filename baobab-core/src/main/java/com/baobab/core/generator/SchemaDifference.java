package com.baobab.core.generator;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * One place where the database and a document's definition do not match.
 *
 * @param document the document type, or null for a table no document uses
 * @param field    the field or column, or null when it is about the whole table
 * @param detail   what it is, in words for a developer
 */
public record SchemaDifference(@JsonProperty("document") @Nullable String document, @JsonProperty("table") String table,
                               @JsonProperty("field") @Nullable String field, @JsonProperty("kind") Kind kind,
                               @JsonProperty("detail") String detail) {

    public enum Kind {
        MISSING_TABLE, MISSING_COLUMN, WRONG_TYPE, UNKNOWN_COLUMN, MISSING_INDEX, UNKNOWN_INDEX, MISSING_LINK,
        /** A unique field whose index waits until existing records stop sharing a value. */
        UNIQUE_WAITING,
        /** A table no document uses, such as one of an app that was taken out by hand. */
        UNUSED_TABLE,
        /** The old data of a field that was removed or changed type. Nothing needs doing. */
        KEPT_COLUMN
    }

    /** Whether someone has to act; a kept column is only there to know about. */
    @JsonProperty("needs_action")
    public boolean needsAction() {
        return kind != Kind.KEPT_COLUMN;
    }
}

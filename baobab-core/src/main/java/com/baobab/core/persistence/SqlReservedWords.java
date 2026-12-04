package com.baobab.core.persistence;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;

import java.util.Locale;
import java.util.Set;

/**
 * Words PostgreSQL or H2 reserve. Baobab writes column names into SQL as they are, so a field
 * stored in its own column cannot use one.
 */
public final class SqlReservedWords {

    private static final Set<String> RESERVED = Set.of(
            "all", "and", "any", "array", "as", "asc", "asymmetric", "authorization", "between", "both", "by",
            "case", "cast", "check", "collate", "column", "constraint", "create", "cross", "current_catalog",
            "current_date", "current_path", "current_role", "current_schema", "current_time", "current_timestamp",
            "current_user", "day", "default", "deferrable", "desc", "distinct", "do", "else", "end", "except",
            "exists", "false", "fetch", "for", "foreign", "from", "full", "grant", "group", "groups", "having",
            "hour", "if", "ilike", "in", "initially", "inner", "intersect", "intersects", "interval", "into", "is",
            "join", "key", "lateral", "leading", "left", "like", "limit", "localtime", "localtimestamp", "minus",
            "minute", "month", "natural", "not", "null", "offset", "on", "only", "or", "order", "outer", "over",
            "partition", "placing", "primary", "qualify", "range", "references", "regexp", "returning", "right",
            "row", "rownum", "rows", "second", "select", "session_user", "set", "some", "symmetric", "system_user",
            "table", "tablesample", "then", "to", "top", "trailing", "true", "uescape", "union", "unique",
            "unknown", "user", "using", "value", "values", "variadic", "verbose", "when", "where", "window",
            "with", "year", "_rowid_");

    private SqlReservedWords() {
    }

    public static boolean isReserved(String identifier) {
        return identifier != null && RESERVED.contains(identifier.toLowerCase(Locale.ROOT));
    }

    /** Refuses a definition whose column-stored field uses a reserved word, naming the field. */
    public static void requireUsableColumns(BResourceDefinition definition) {
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() == FieldStorage.PHYSICAL && isReserved(field.fieldname())) {
                throw new BaobabValidationException("'" + field.fieldname() + "' is reserved by the database. "
                        + "Rename the field, for example to '" + field.fieldname() + "_" + "ref'.");
            }
        }
    }
}

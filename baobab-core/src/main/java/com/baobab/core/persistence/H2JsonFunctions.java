package com.baobab.core.persistence;

import com.baobab.core.utils.BaobabJsonUtils;

import java.util.Map;

/**
 * JSON helpers H2 calls from SQL, since H2 has no JSON path function. {@link BaobabSqlDialect#prepare} registers
 * them on H2 databases; PostgreSQL uses its own JSON operators.
 */
public final class H2JsonFunctions {
    /** The SQL name of {@link #text}. */
    public static final String TEXT = "BAOBAB_JSON_TEXT";

    private H2JsonFunctions() {}

    /** One top-level field of a JSON object as text, like PostgreSQL's {@code ->>}; null when absent or not an object. */
    public static String text(String json, String field) {
        if (json == null || json.isBlank() || field == null) return null;
        Map<String, Object> values;
        try {
            values = BaobabJsonUtils.toMap(json);
        } catch (RuntimeException notAnObject) {
            return null;
        }
        Object value = values.get(field);
        if (value == null) return null;
        return value instanceof Map<?, ?> || value instanceof Iterable<?> ? BaobabJsonUtils.toJson(value) : String.valueOf(value);
    }
}

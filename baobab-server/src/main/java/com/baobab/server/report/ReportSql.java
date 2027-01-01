package com.baobab.server.report;

import com.baobab.core.exception.BaobabValidationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * An SQL report's {@code :fieldname} placeholders turned into bound {@code ?} values, in order. Quoted text, quoted
 * names, comments and {@code ::} casts are left alone, so {@code ':x'} or {@code amount::numeric} stay as written.
 * Each value is bound with its filter's type ({@code CAST(? AS DATE)} for a Date, and so on), so an empty filter is a
 * typed NULL and {@code (:status IS NULL OR status = :status)} makes a filter optional. A document table may be
 * written {@code tabTask} or {@code "tabTask"}: it is written the way the database needs (quoted on PostgreSQL, where
 * table names keep their capitals), so one report runs on PostgreSQL and on H2 alike.
 */
final class ReportSql {
    record Bound(String sql, List<Object> parameters) {
    }

    private ReportSql() {
    }

    static Bound bind(String sql, Map<String, Object> values, Set<String> known) {
        return bind(sql, values, known.stream().collect(Collectors.toMap(name -> name, name -> "Data")));
    }

    /** {@code types} maps each filter to its field type: Data, Date, Datetime, Int, Float, Currency, Check, Select or Link. */
    static Bound bind(String sql, Map<String, Object> values, Map<String, String> types) {
        return bind(sql, values, types, UnaryOperator.identity());
    }

    /** As above, with {@code tables} writing a document table's name ({@code tabTask}) as the database needs it. */
    static Bound bind(String sql, Map<String, Object> values, Map<String, String> types, UnaryOperator<String> tables) {
        Set<String> known = types.keySet();
        StringBuilder out = new StringBuilder(sql.length());
        List<Object> parameters = new ArrayList<>();
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '"' && TABLE.matcher(sql.substring(i + 1, Math.max(i + 1, closing(sql, i, c) - 1))).matches()) {
                int end = closing(sql, i, c);
                out.append(tables.apply(sql.substring(i + 1, end - 1)));
                i = end;
            } else if (c == '\'' || c == '"') {
                int end = closing(sql, i, c);
                out.append(sql, i, end);
                i = end;
            } else if (Character.isLetter(c) && (i == 0 || !word(sql.charAt(i - 1)))) {
                int end = i;
                while (end < sql.length() && word(sql.charAt(end))) end++;
                String name = sql.substring(i, end);
                out.append(TABLE.matcher(name).matches() ? tables.apply(name) : name);
                i = end;
            } else if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                int end = sql.indexOf('\n', i);
                end = end < 0 ? sql.length() : end;
                out.append(sql, i, end);
                i = end;
            } else if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                end = end < 0 ? sql.length() : end + 2;
                out.append(sql, i, end);
                i = end;
            } else if (c == ':' && i + 1 < sql.length() && sql.charAt(i + 1) == ':') {
                out.append("::");
                i += 2;
            } else if (c == ':' && i + 1 < sql.length() && (Character.isLetter(sql.charAt(i + 1)) || sql.charAt(i + 1) == '_')) {
                int end = i + 1;
                while (end < sql.length() && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '_')) end++;
                String name = sql.substring(i + 1, end);
                if (!known.contains(name)) {
                    throw new BaobabValidationException("The SQL uses :" + name + ", which is not one of its filters to fill in.");
                }
                out.append("CAST(? AS ").append(sqlType(types.get(name))).append(')');
                Object value = text(values.get(name));
                if (value != null && "link".equalsIgnoreCase(String.valueOf(types.get(name)).trim())) {
                    // Link columns hold record ids, so the filter's value must be one.
                    try {
                        UUID.fromString(value.toString());
                    } catch (IllegalArgumentException notAnId) {
                        throw new BaobabValidationException("The filter " + name + " needs a record picked from its list.");
                    }
                }
                parameters.add(value);
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return new Bound(out.toString(), parameters);
    }

    private static String sqlType(String fieldtype) {
        return switch (fieldtype == null ? "" : fieldtype.trim().toLowerCase(Locale.ROOT)) {
            case "date" -> "DATE";
            case "datetime" -> "TIMESTAMP";
            case "int" -> "BIGINT";
            case "float", "currency" -> "DECIMAL(30, 10)";
            case "check" -> "BOOLEAN";
            case "link" -> "UUID";
            default -> "VARCHAR(4000)";
        };
    }

    /** Values go to the database as text and are cast there, the same way on PostgreSQL and H2. */
    private static Object text(Object value) {
        if (value == null || value instanceof String text && text.isBlank()) return null;
        if (value instanceof Boolean flag) return flag ? "true" : "false";
        if (value instanceof Number number && "1".equals(number.toString())) return number.toString();
        return value.toString();
    }

    /** A document table: {@code tab} and a capital, so {@code table}, {@code tab_order} and the like are left alone. */
    private static final Pattern TABLE = Pattern.compile("tab[A-Z][A-Za-z0-9_]*");

    private static boolean word(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static int closing(String sql, int start, char quote) {
        int i = start + 1;
        while (i < sql.length()) {
            if (sql.charAt(i) == quote) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return sql.length();
    }
}

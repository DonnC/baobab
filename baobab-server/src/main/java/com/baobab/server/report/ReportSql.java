package com.baobab.server.report;

import com.baobab.core.exception.BaobabValidationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An SQL report's {@code :fieldname} placeholders turned into bound {@code ?} values, in order. Quoted text, quoted
 * names, comments and {@code ::} casts are left alone, so {@code ':x'} or {@code amount::numeric} stay as written.
 */
final class ReportSql {
    record Bound(String sql, List<Object> parameters) {
    }

    private ReportSql() {
    }

    static Bound bind(String sql, Map<String, Object> values, Set<String> known) {
        StringBuilder out = new StringBuilder(sql.length());
        List<Object> parameters = new ArrayList<>();
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                int end = closing(sql, i, c);
                out.append(sql, i, end);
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
                out.append('?');
                parameters.add(values.get(name));
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return new Bound(out.toString(), parameters);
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

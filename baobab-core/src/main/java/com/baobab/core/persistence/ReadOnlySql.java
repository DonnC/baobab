package com.baobab.core.persistence;

import com.baobab.core.exception.BaobabValidationException;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Refuses raw SQL that could change data, with a message a developer can act on.
 * The database is the real guarantee: {@link BaobabDB#sql} also runs every query in a
 * transaction that is rolled back, and read-only on PostgreSQL.
 */
public final class ReadOnlySql {

    private static final Pattern STARTS_AS_QUERY = Pattern.compile("^\\s*(select|with)\\b");
    // H2 reads changed rows with OLD/NEW/FINAL TABLE (...); PostgreSQL changes data inside WITH.
    private static final Pattern CHANGES_DATA = Pattern.compile(
            "\\b(insert|update|delete|merge|truncate|drop|alter|create|grant|revoke|copy|(old|new|final)\\s+table)\\b");

    private ReadOnlySql() {
    }

    public static void requireReadOnly(String sql) {
        String code = withoutLiteralsAndComments(sql).toLowerCase(Locale.ROOT);
        if (!STARTS_AS_QUERY.matcher(code).find()) {
            throw new BaobabValidationException("Raw SQL must be a single SELECT or WITH query");
        }
        String trimmed = code.strip();
        if (trimmed.endsWith(";")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.contains(";")) {
            throw new BaobabValidationException("Raw SQL must be a single statement");
        }
        // Checked on the text as written too, inside quotes and comments: quoting rules differ between databases
        // (E'\'' escapes on PostgreSQL), so a ; that looks quoted here could end a statement there.
        String raw = sql.strip();
        if (raw.endsWith(";")) raw = raw.substring(0, raw.length() - 1);
        if (raw.indexOf(';') >= 0) {
            throw new BaobabValidationException("Raw SQL must be a single statement: remove every ; (also inside quotes and comments).");
        }
        Matcher matcher = CHANGES_DATA.matcher(trimmed);
        if (matcher.find()) {
            throw new BaobabValidationException("Raw SQL is read-only; '" + matcher.group().toUpperCase(Locale.ROOT)
                    + "' is not allowed. Change documents through their service so hooks and history apply.");
        }
    }

    /** Blanks out quoted text and comments so their contents are never mistaken for SQL. */
    static String withoutLiteralsAndComments(String sql) {
        StringBuilder code = new StringBuilder(sql.length());
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (c == '\'' || c == '"') {
                int end = i + 1;
                while (end < sql.length()) {
                    if (sql.charAt(end) == c) {
                        if (end + 1 < sql.length() && sql.charAt(end + 1) == c) {
                            end += 2;
                            continue;
                        }
                        break;
                    }
                    end++;
                }
                code.append(c == '"' ? " q " : " '' ");
                i = end + 1;
            } else if (c == '-' && next == '-') {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? sql.length() : end;
                code.append(' ');
            } else if (c == '/' && next == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? sql.length() : end + 2;
                code.append(' ');
            } else if (c == '$') {
                // PostgreSQL dollar quoting: $$...$$ or $tag$...$tag$
                Matcher tag = DOLLAR_TAG.matcher(sql).region(i, sql.length());
                if (tag.lookingAt()) {
                    int end = sql.indexOf(tag.group(), tag.end());
                    i = end < 0 ? sql.length() : end + tag.group().length();
                    code.append(" '' ");
                } else {
                    code.append(c);
                    i++;
                }
            } else {
                code.append(c);
                i++;
            }
        }
        return code.toString();
    }

    private static final Pattern DOLLAR_TAG = Pattern.compile("\\$[A-Za-z_]*\\$");
}

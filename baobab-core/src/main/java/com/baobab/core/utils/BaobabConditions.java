package com.baobab.core.utils;

import com.baobab.core.document.BaobabDocument;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Field conditions written as {@code [field, operator, value]}, checked against one record in memory. Notification
 * rules and workflow routes use them, with the operators list filters know: {@code = != > >= < <= like in is}.
 * Numbers compare as numbers, everything else as text; {@code is} takes {@code "set"} or {@code "not set"}.
 */
public final class BaobabConditions {
    public static final Set<String> OPERATORS = Set.of("=", "!=", ">", ">=", "<", "<=", "like", "in", "is");

    private BaobabConditions() {
    }

    /** True when every condition holds; an empty list always holds. */
    public static boolean matches(List<List<Object>> conditions, BaobabDocument document) {
        for (List<Object> condition : conditions) {
            if (!holds(document.fieldValue(String.valueOf(condition.get(0))), String.valueOf(condition.get(1)), condition.get(2))) return false;
        }
        return true;
    }

    public static boolean holds(Object actual, String operator, Object expected) {
        String value = text(actual);
        return switch (operator) {
            case "is" -> "not set".equalsIgnoreCase(String.valueOf(expected)) ? value == null : value != null;
            case "=" -> value != null && compare(value, expected) == 0;
            case "!=" -> value == null || compare(value, expected) != 0;
            case ">" -> value != null && compare(value, expected) > 0;
            case ">=" -> value != null && compare(value, expected) >= 0;
            case "<" -> value != null && compare(value, expected) < 0;
            case "<=" -> value != null && compare(value, expected) <= 0;
            case "like" -> value != null && value.toLowerCase().contains(String.valueOf(expected).replace("%", "").toLowerCase());
            case "in" -> value != null && (expected instanceof Collection<?> options
                    ? options.stream().map(String::valueOf).anyMatch(value::equals)
                    : List.of(String.valueOf(expected).split("\\s*,\\s*")).contains(value));
            default -> false;
        };
    }

    private static int compare(String value, Object expected) {
        String other = text(expected);
        if (other == null) return 1;
        if ("true".equals(other) || "false".equals(other)) {
            String flag = "1".equals(value) ? "true" : "0".equals(value) ? "false" : value;
            return flag.equalsIgnoreCase(other) ? 0 : 1;
        }
        try {
            return new BigDecimal(value).compareTo(new BigDecimal(other));
        } catch (NumberFormatException notNumbers) {
            return value.compareTo(other);
        }
    }

    private static String text(Object value) {
        if (value == null) return null;
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }
}

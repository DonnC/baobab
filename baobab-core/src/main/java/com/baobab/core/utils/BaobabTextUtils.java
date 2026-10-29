package com.baobab.core.utils;

import com.baobab.core.exception.BaobabValidationException;

import java.util.Locale;

/**
 * Text checks and conversions shared by services, persistence and metadata code.
 */
public final class BaobabTextUtils {

    private BaobabTextUtils() {
    }

    public static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** Trimmed value, or null when nothing but whitespace was given. */
    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Trimmed value of a required user input; blank input is a validation error naming the field. */
    public static String requireText(String value, String label) {
        if (!hasText(value)) {
            throw new BaobabValidationException(label + " is required.");
        }
        return value.trim();
    }

    /** Trimmed, lower-case form for case-insensitive comparison; never null. */
    public static String normalizedKey(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /** {@code due_date} becomes {@code dueDate}, the Java property behind a field name. */
    public static String toCamelCase(String value) {
        StringBuilder builder = new StringBuilder();
        boolean capitalizeNext = false;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '_') {
                capitalizeNext = true;
                continue;
            }
            if (builder.isEmpty()) {
                builder.append(Character.toLowerCase(current));
                capitalizeNext = false;
            } else if (capitalizeNext) {
                builder.append(Character.toUpperCase(current));
                capitalizeNext = false;
            } else {
                builder.append(current);
            }
        }
        return builder.toString();
    }
}

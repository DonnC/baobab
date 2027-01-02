package com.baobab.core.metadata;

import com.baobab.core.utils.BaobabDurations;
import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Checks each field's default against its type when a design is saved. A default that does not fit
 * (say "Pending" left on a field changed from Select to Date) would otherwise break every save of a record.
 * A Date default of "Today", or a Date and time default of "Now" or "Today", means the moment a record is made.
 */
public final class FieldDefaults {

    private FieldDefaults() {
    }

    /** Refuses the definition when a default does not suit its field, naming the field and what fits. */
    public static void requireValidDefaults(BResourceDefinition definition) {
        for (BFieldDefinition field : definition.fields()) {
            String problem = problem(field);
            if (problem != null) {
                throw new BaobabValidationException("The default \"" + field.defaultValue() + "\" does not suit "
                        + name(field) + ": " + problem + " Change it or clear it.");
            }
        }
    }

    /** What is wrong with the field's default, or null when it fits. */
    static String problem(BFieldDefinition field) {
        Object value = field.defaultValue();
        if (value == null || field.fieldtype() == null) {
            return null;
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        return switch (field.fieldtype()) {
            case INT -> isWholeNumber(value, text) ? null : "it is a whole-number field.";
            case FLOAT, CURRENCY, PERCENT -> isNumber(value, text) ? null : "it is a number field.";
            case DURATION -> BaobabDurations.parse(text).isPresent() ? null : "it is a length of time; write it like 1h 30m, 90m or 1:30.";
            case DATE -> isWord(text, "today") || parses(() -> LocalDate.parse(text)) ? null
                    : "it is a date field; write a date like 2026-12-31, or Today.";
            case DATETIME -> isWord(text, "now") || isWord(text, "today") || isDateTime(text) ? null
                    : "it is a date and time field; write one like 2026-12-31T09:00:00, a time like 09:00, or Now.";
            case SELECT -> {
                List<String> options = options(field.options());
                yield options.isEmpty() || options.contains(text) ? null
                        : "it is not one of the options (" + String.join(", ", options) + ").";
            }
            default -> null;
        };
    }

    /**
     * The value a new record takes from the field's default: "Today" and "Now" become the current date or time in the
     * server's time zone (forms fill them in the person's own); any other default is returned as it is.
     */
    public static Object resolve(BFieldDefinition field) {
        Object value = field.defaultValue();
        if (!(value instanceof String text) || field.fieldtype() == null) {
            return value;
        }
        if (field.fieldtype() == BFieldType.DATE && isWord(text, "today")) {
            return LocalDate.now(zone()).toString();
        }
        if (field.fieldtype() == BFieldType.DATETIME && isWord(text, "now")) {
            return LocalDateTime.now(zone()).truncatedTo(ChronoUnit.SECONDS).toString();
        }
        if (field.fieldtype() == BFieldType.DATETIME && isWord(text, "today")) {
            return LocalDate.now(zone()).atStartOfDay().toString();
        }
        return value;
    }

    private static boolean isWord(String text, String word) {
        return text.trim().toLowerCase(Locale.ROOT).equals(word);
    }

    private static boolean isWholeNumber(Object value, String text) {
        if (value instanceof Number number) {
            return number.doubleValue() == Math.rint(number.doubleValue());
        }
        try {
            new BigDecimal(text).toBigIntegerExact();
            return true;
        } catch (ArithmeticException | NumberFormatException exception) {
            return false;
        }
    }

    private static boolean isNumber(Object value, String text) {
        if (value instanceof Number) {
            return true;
        }
        try {
            new BigDecimal(text);
            return true;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static boolean isDateTime(String text) {
        return parses(() -> OffsetDateTime.parse(text))
                || parses(() -> LocalDateTime.parse(text))
                || parses(() -> Instant.parse(text))
                || parses(() -> LocalTime.parse(text))
                || parses(() -> LocalDate.parse(text));
    }

    private static boolean parses(Runnable parse) {
        try {
            parse.run();
            return true;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static List<String> options(String options) {
        if (options == null || options.isBlank()) {
            return List.of();
        }
        return Arrays.stream(options.split("\n")).map(String::trim).filter(option -> !option.isEmpty()).toList();
    }

    private static String name(BFieldDefinition field) {
        return field.label() == null || field.label().isBlank() ? field.fieldname() : field.label();
    }

    /** The workspace's time zone, or the server's outside a running application. */
    private static ZoneId zone() {
        try {
            return Baobab.settings().regional().timeZone();
        } catch (RuntimeException notRunning) {
            return ZoneId.systemDefault();
        }
    }
}

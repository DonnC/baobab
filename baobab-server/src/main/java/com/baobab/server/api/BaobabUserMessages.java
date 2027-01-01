package com.baobab.server.api;

import com.baobab.core.exception.ErrorCode;
import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.audit.BaobabReference;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Date;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns technical failures into messages a user can act on, without class names, SQL or stack detail.
 * Anything it does not recognise is left to the caller, which shows a reference to the logged error.
 */
final class BaobabUserMessages {

    record Translation(HttpStatus status, String message, ErrorCode code) {
    }

    private static final ErrorCode VALIDATION_CODE = BaobabErrors.INVALID;
    private static final Pattern NUMBER_INPUT = Pattern.compile("For input string: \"(.*)\"");

    private BaobabUserMessages() {
    }

    /** The message for a failure users cannot fix, with the code and the reference that find its log entry. */
    static String unexpected(ErrorCode code) {
        return "Something went wrong on the server and nothing was saved. (" + code.code()
                + BaobabReference.current().map(reference -> ", " + reference).orElse("") + ")";
    }

    /** A plain message for a bad value or a broken data rule anywhere in the causes, or null. */
    static Translation translate(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof InvalidFormatException invalid) {
                return badValue("\"" + invalid.getValue() + "\" is not a valid " + typeName(invalid.getTargetType())
                        + fieldSuffix(invalid) + ".");
            }
            if (cause instanceof MismatchedInputException mismatched) {
                return badValue("The value" + fieldSuffix(mismatched) + " should be "
                        + article(typeName(mismatched.getTargetType())) + ".");
            }
            if (cause instanceof DateTimeParseException parse) {
                return badValue("\"" + parse.getParsedString() + "\" is not a valid date or time.");
            }
            if (cause instanceof NumberFormatException number && number.getMessage() != null) {
                Matcher input = NUMBER_INPUT.matcher(number.getMessage());
                return badValue(input.find() ? "\"" + input.group(1) + "\" is not a valid number." : "A value is not a valid number.");
            }
            if (cause instanceof DataIntegrityViolationException integrity) {
                return integrity(integrity);
            }
        }
        return null;
    }

    static Translation translate(DataIntegrityViolationException integrity) {
        return integrity(integrity);
    }

    private static Translation integrity(DataIntegrityViolationException integrity) {
        String detail = String.valueOf(integrity.getMostSpecificCause().getMessage()).toLowerCase(Locale.ROOT);
        if (detail.contains("unique") || detail.contains("duplicate")) {
            return new Translation(HttpStatus.CONFLICT, "Another record already has this value.", BaobabErrors.ALREADY_EXISTS);
        }
        if (detail.contains("foreign key") || detail.contains("referential")) {
            return new Translation(HttpStatus.CONFLICT,
                    "This is linked to a record that is missing, or still used by other records.", BaobabErrors.IN_USE);
        }
        if (detail.contains("null")) {
            return new Translation(HttpStatus.BAD_REQUEST, "A required value is missing.", VALIDATION_CODE);
        }
        if (detail.contains("too long") || detail.contains("value too large")) {
            return new Translation(HttpStatus.BAD_REQUEST, "A value is longer than its field allows.", VALIDATION_CODE);
        }
        return new Translation(HttpStatus.CONFLICT, "The change breaks a data rule, so it was not saved.", BaobabErrors.INVALID);
    }

    private static Translation badValue(String message) {
        return new Translation(HttpStatus.BAD_REQUEST, message, VALIDATION_CODE);
    }

    private static String fieldSuffix(DatabindException exception) {
        String field = null;
        for (JacksonException.Reference reference : exception.getPath()) {
            if (reference.getPropertyName() != null) {
                field = reference.getPropertyName();
            }
        }
        return field == null ? "" : " for " + label(field);
    }

    /** {@code issueDate} or {@code issue_date} becomes {@code Issue date}. */
    static String label(String field) {
        String spaced = field.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replace('_', ' ').trim().toLowerCase(Locale.ROOT);
        return spaced.isEmpty() ? field : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static String typeName(Class<?> type) {
        if (type == null) {
            return "value";
        }
        if (type == LocalDate.class) {
            return "date";
        }
        if (type == LocalTime.class) {
            return "time";
        }
        if (Temporal.class.isAssignableFrom(type) || type == Date.class) {
            return "date and time";
        }
        if (type == Boolean.class || type == boolean.class) {
            return "yes or no";
        }
        if (type == Integer.class || type == int.class || type == Long.class || type == long.class) {
            return "whole number";
        }
        if (Number.class.isAssignableFrom(type) || type.isPrimitive()) {
            return "number";
        }
        if (type == UUID.class) {
            return "record reference";
        }
        if (Collection.class.isAssignableFrom(type) || type.isArray()) {
            return "list";
        }
        if (type == String.class) {
            return "text";
        }
        return "value";
    }

    private static String article(String noun) {
        return ("aeiou".indexOf(noun.charAt(0)) >= 0 ? "an " : "a ") + noun;
    }
}

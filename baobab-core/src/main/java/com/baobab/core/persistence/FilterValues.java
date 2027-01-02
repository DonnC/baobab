package com.baobab.core.persistence;

import com.baobab.core.utils.BaobabDurations;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.utils.BaobabUuidUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Locale;
import java.util.UUID;

/**
 * Filter values as their field's column expects them, so the same filter works on every database whether it comes
 * from a request or from code: a linked record's id may be a UUID or its text, a date may be a date or its text.
 */
public final class FilterValues {

    private FilterValues() {
    }

    /** {@code text} as the field's own type; fields kept in JSON compare as text. A value that does not suit is refused. */
    public static Object fromText(BFieldDefinition field, String text, BResourceRegistry registry) {
        if (field.storage() == FieldStorage.JSONB) {
            return text;
        }
        String value = text.trim();
        try {
            return switch (field.fieldtype()) {
                case INT -> Long.parseLong(value);
                case FLOAT, CURRENCY, PERCENT -> new BigDecimal(value);
                case DURATION -> BaobabDurations.parse(value).orElseThrow(() -> new NumberFormatException(value));
                case DATE -> LocalDate.parse(value);
                case DATETIME -> dateTime(value);
                case BOOLEAN, CHECK -> bool(value);
                case LINK -> holdsIds(field, registry) ? BaobabUuidUtils.toUuid(value) : text;
                default -> text;
            };
        } catch (IllegalArgumentException | DateTimeParseException exception) {
            throw new BaobabValidationException("\"" + text + "\" is not a valid value for " + field.label() + ".");
        }
    }

    /** The value of a filter written in code, ready to bind: text becomes the field's type, and ids in text fields text. */
    static Object toBind(BFieldDefinition field, FilterCriterion filter, BResourceRegistry registry) {
        Object value = filter.value();
        if (value == null || filter.operator() == SqlFilterOperator.LIKE || filter.operator() == SqlFilterOperator.ILIKE) {
            return value;
        }
        return value instanceof Collection<?> values
                ? values.stream().map(item -> one(field, item, registry)).toList()
                : one(field, value, registry);
    }

    private static Object one(BFieldDefinition field, Object value, BResourceRegistry registry) {
        if (value instanceof String text) {
            return fromText(field, text, registry);
        }
        boolean plain = value instanceof UUID || value instanceof Number || value instanceof Boolean || value instanceof Enum<?>;
        return plain && holdsText(field, registry) ? value.toString() : value;
    }

    private static boolean holdsText(BFieldDefinition field, BResourceRegistry registry) {
        return field.storage() == FieldStorage.JSONB || switch (field.fieldtype()) {
            case DATA, TEXT, TEXTEDITOR, SELECT -> true;
            case LINK -> !holdsIds(field, registry);
            default -> false;
        };
    }

    /** A link to a registered document type, or the record's own id, is a UUID column; any other link is text. */
    private static boolean holdsIds(BFieldDefinition field, BResourceRegistry registry) {
        if (field.fieldtype() != BFieldType.LINK) {
            return false;
        }
        return field.storage() == FieldStorage.SYSTEM || field.options() != null && !field.options().isBlank()
                && registry != null && registry.find(field.options()).isPresent();
    }

    private static OffsetDateTime dateTime(String value) {
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException notOffset) {
            ZoneId zone = ZoneId.systemDefault();
            if (value.length() == 10) {
                return LocalDate.parse(value).atStartOfDay(zone).toOffsetDateTime();
            }
            return LocalDateTime.parse(value).atZone(zone).toOffsetDateTime();
        }
    }

    private static Boolean bool(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "1", "true", "yes" -> Boolean.TRUE;
            case "0", "false", "no" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException(value);
        };
    }
}

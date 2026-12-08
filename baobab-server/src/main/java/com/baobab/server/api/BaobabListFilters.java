package com.baobab.server.api;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.utils.BaobabUuidUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns a list request's filters and sort into checked criteria. Every field must be one of the document's
 * own, the current user must be able to see it, and every value must suit the field's type, so a bad request
 * gets a plain 400 rather than a database error, on PostgreSQL as on H2.
 *
 * <p>{@code filters} is a JSON array of {@code [field, operator, value]} triples. Operators: {@code =},
 * {@code !=}, {@code >}, {@code >=}, {@code <}, {@code <=}, {@code like} (ignores case; {@code %} matches
 * anything), {@code in} (a list of values), and {@code is} with {@code "set"} or {@code "not set"}.</p>
 */
@Component
public class BaobabListFilters {

    private static final Map<String, BFieldType> SYSTEM_FIELDS = Map.of(
            "name", BFieldType.DATA,
            "owner", BFieldType.DATA,
            "created_by", BFieldType.DATA,
            "modified_by", BFieldType.DATA,
            "created_at", BFieldType.DATETIME,
            "modified_at", BFieldType.DATETIME,
            "docstatus", BFieldType.INT);

    private static final Set<BFieldType> TEXT_TYPES = Set.of(
            BFieldType.DATA, BFieldType.TEXT, BFieldType.SELECT, BFieldType.TEXTEDITOR);

    /** Values a field policy would hide or mask show up changed when this passes through it. */
    private static final String PROBE = "\u0000baobab-list-probe";

    private final BResourceRegistry registry;
    private final BaobabFieldPolicies fieldPolicies;
    private final ObjectMapper objectMapper;

    public BaobabListFilters(BResourceRegistry registry, BaobabFieldPolicies fieldPolicies, ObjectMapper objectMapper) {
        this.registry = registry;
        this.fieldPolicies = fieldPolicies;
        this.objectMapper = objectMapper;
    }

    /** The criteria in {@code filtersJson}, which may be null or blank. */
    public List<FilterCriterion> parse(String documentType, String filtersJson) {
        if (filtersJson == null || filtersJson.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(filtersJson);
        } catch (JsonProcessingException exception) {
            throw new BaobabValidationException("The filters are not valid JSON.");
        }
        if (!root.isArray()) {
            throw new BaobabValidationException("The filters must be a list of [field, operator, value].");
        }
        Fields fields = fields(documentType);
        List<FilterCriterion> criteria = new ArrayList<>();
        for (JsonNode triple : root) {
            if (!triple.isArray() || triple.size() != 3 || !triple.get(0).isTextual() || !triple.get(1).isTextual()) {
                throw new BaobabValidationException("Each filter must be [field, operator, value].");
            }
            criteria.add(criterion(fields, triple.get(0).asText(), triple.get(1).asText(), triple.get(2)));
        }
        return criteria;
    }

    /** {@code field = value}, as sent in a plain query parameter. */
    public FilterCriterion equalTo(String documentType, String fieldname, String value) {
        BFieldDefinition field = fields(documentType).require(fieldname);
        return new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, convert(field, value));
    }

    /** The order for {@code orderBy} and {@code direction} ({@code asc} or {@code desc}), or null for newest first. */
    public ListOrder order(String documentType, String orderBy, String direction) {
        if (orderBy == null || orderBy.isBlank()) {
            return null;
        }
        BFieldDefinition field = fields(documentType).require(orderBy);
        if (field.fieldtype() == BFieldType.TABLE) {
            throw new BaobabValidationException("A list cannot be sorted by the table " + field.label() + ".");
        }
        if (field.fieldtype() == BFieldType.SECRET) {
            throw new BaobabValidationException("A list cannot be sorted by the secret " + field.label() + ".");
        }
        String normalized = direction == null || direction.isBlank() ? "asc" : direction.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "asc" -> ListOrder.ascending(field.fieldname());
            case "desc" -> ListOrder.descending(field.fieldname());
            default -> throw new BaobabValidationException("Sort order must be asc or desc.");
        };
    }

    private FilterCriterion criterion(Fields fields, String fieldname, String operator, JsonNode value) {
        BFieldDefinition field = fields.require(fieldname);
        if (field.fieldtype() == BFieldType.TABLE) {
            throw new BaobabValidationException("A list cannot be filtered by the table " + field.label() + ".");
        }
        if (field.fieldtype() == BFieldType.SECRET) {
            throw new BaobabValidationException("A list cannot be filtered by the secret " + field.label() + ".");
        }
        String name = field.fieldname();
        switch (operator.trim().toLowerCase(Locale.ROOT)) {
            case "is" -> {
                String state = value.isTextual() ? value.asText().trim().toLowerCase(Locale.ROOT) : "";
                return switch (state) {
                    case "set" -> new FilterCriterion(name, SqlFilterOperator.NE, null);
                    case "not set" -> new FilterCriterion(name, SqlFilterOperator.EQ, null);
                    default -> throw new BaobabValidationException("Use \"set\" or \"not set\" with is.");
                };
            }
            case "like" -> {
                if (!TEXT_TYPES.contains(field.fieldtype()) && field.storage() != FieldStorage.JSONB) {
                    throw new BaobabValidationException(field.label() + " is not text, so it cannot be searched with like.");
                }
                return new FilterCriterion(name, SqlFilterOperator.ILIKE, scalar(field, value));
            }
            case "in" -> {
                if (!value.isArray()) {
                    throw new BaobabValidationException("Use a list of values with in.");
                }
                List<Object> values = new ArrayList<>();
                value.forEach(item -> values.add(convert(field, scalar(field, item))));
                return new FilterCriterion(name, SqlFilterOperator.IN, values);
            }
            default -> {
                SqlFilterOperator comparison = comparison(operator);
                if (value.isNull()) {
                    throw new BaobabValidationException("Use is \"not set\" to find records where "
                            + field.label() + " is empty.");
                }
                return new FilterCriterion(name, comparison, convert(field, scalar(field, value)));
            }
        }
    }

    private static SqlFilterOperator comparison(String operator) {
        return switch (operator.trim()) {
            case "=" -> SqlFilterOperator.EQ;
            case "!=" -> SqlFilterOperator.NE;
            case ">" -> SqlFilterOperator.GT;
            case ">=" -> SqlFilterOperator.GTE;
            case "<" -> SqlFilterOperator.LT;
            case "<=" -> SqlFilterOperator.LTE;
            default -> throw new BaobabValidationException("Unknown filter operator: " + operator
                    + ". Use =, !=, >, >=, <, <=, like, in or is.");
        };
    }

    private static String scalar(BFieldDefinition field, JsonNode value) {
        if (value == null || !value.isValueNode() || value.isNull()) {
            throw new BaobabValidationException("Give a single value to filter " + field.label() + " by.");
        }
        return value.asText();
    }

    /** {@code text} as the field's own type; fields kept in JSON compare as text. */
    static Object convert(BFieldDefinition field, String text) {
        if (field.storage() == FieldStorage.JSONB) {
            return text;
        }
        String value = text.trim();
        try {
            return switch (field.fieldtype()) {
                case INT -> Long.parseLong(value);
                case FLOAT, CURRENCY -> new BigDecimal(value);
                case DATE -> LocalDate.parse(value);
                case DATETIME -> dateTime(value);
                case BOOLEAN, CHECK -> bool(value);
                case LINK -> BaobabUuidUtils.toUuid(value);
                default -> text;
            };
        } catch (NumberFormatException | DateTimeParseException exception) {
            throw new BaobabValidationException("\"" + text + "\" is not a valid value for " + field.label() + ".");
        } catch (IllegalArgumentException exception) {
            throw new BaobabValidationException("\"" + text + "\" is not a valid value for " + field.label() + ".");
        }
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

    private Fields fields(String documentType) {
        BResourceDefinition definition = registry.getRequired(documentType);
        return new Fields(definition, hiddenFields(definition));
    }

    /**
     * Fields a policy hides or masks for the current user. Filtering or sorting by them would reveal their
     * values a guess at a time, so they are refused.
     */
    private Set<String> hiddenFields(BResourceDefinition definition) {
        Map<String, Object> probe = new java.util.HashMap<>();
        definition.fields().forEach(field -> probe.put(field.fieldname(), PROBE));
        SYSTEM_FIELDS.keySet().forEach(fieldname -> probe.put(fieldname, PROBE));
        Map<String, Object> seen = new java.util.HashMap<>(probe);
        try {
            fieldPolicies.beforeResponse(definition.resourceName(), seen);
        } catch (RuntimeException policyNeedsRealValues) {
            // A policy that cannot handle the probe still has its declared hidden fields below.
        }
        Set<String> hidden = new java.util.HashSet<>(fieldPolicies.hiddenFields(definition.resourceName()));
        probe.forEach((fieldname, value) -> {
            if (!seen.containsKey(fieldname) || !PROBE.equals(seen.get(fieldname))) {
                hidden.add(fieldname);
            }
        });
        return hidden;
    }

    private record Fields(BResourceDefinition definition, Set<String> hidden) {
        BFieldDefinition require(String fieldname) {
            String name = fieldname == null ? "" : fieldname.trim();
            BFieldDefinition field = null;
            BFieldType systemType = SYSTEM_FIELDS.get(name);
            if (systemType != null) {
                field = new BFieldDefinition("system-" + name, name, name, systemType, FieldStorage.SYSTEM,
                        true, null, true, true);
            } else {
                field = definition.fields().stream()
                        .filter(candidate -> candidate.fieldname().equals(name))
                        .findFirst()
                        .orElse(null);
            }
            if (field == null || hidden.contains(name)) {
                throw new BaobabValidationException(definition.resourceLabel() + " has no field " + name + " to filter or sort by.");
            }
            return field;
        }
    }
}

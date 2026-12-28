package com.baobab.core.batch;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Filters kept in a batch's background job and read back for each page, with their values' types: a date stays a
 * date, so the database compares it as one.
 */
final class BatchFilters {
    private BatchFilters() {
    }

    static List<Map<String, Object>> write(List<FilterCriterion> filters) {
        List<Map<String, Object>> written = new ArrayList<>();
        for (FilterCriterion filter : filters) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("field", filter.field());
            entry.put("operator", filter.operator().name());
            if (filter.operator() == SqlFilterOperator.ANY_OF) {
                entry.put("groups", filter.groups().stream().map(BatchFilters::write).toList());
            } else {
                entry.put("value", value(filter.value()));
            }
            written.add(entry);
        }
        return written;
    }

    @SuppressWarnings("unchecked")
    static List<FilterCriterion> read(Object stored) {
        List<FilterCriterion> filters = new ArrayList<>();
        if (!(stored instanceof List<?> list)) return filters;
        for (Object item : list) {
            Map<String, Object> entry = (Map<String, Object>) item;
            SqlFilterOperator operator = SqlFilterOperator.valueOf((String) entry.get("operator"));
            if (operator == SqlFilterOperator.ANY_OF) {
                List<List<FilterCriterion>> groups = ((List<Object>) entry.get("groups")).stream().map(BatchFilters::read).toList();
                filters.add(new FilterCriterion("*", SqlFilterOperator.ANY_OF, groups));
            } else {
                filters.add(new FilterCriterion((String) entry.get("field"), operator, back(entry.get("value"))));
            }
        }
        return filters;
    }

    private static Object value(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Integer || value instanceof Long) return value;
        if (value instanceof Collection<?> items) return Map.of("list", items.stream().map(BatchFilters::value).toList());
        String kind = value instanceof Instant ? "instant" : value instanceof LocalDate ? "date" : value instanceof LocalDateTime ? "datetime"
                : value instanceof UUID ? "uuid" : value instanceof BigDecimal || value instanceof Double || value instanceof Float ? "decimal"
                : value instanceof Enum<?> ? "text" : null;
        if (kind == null) throw new BaobabValidationException("A batch filter can't keep a " + value.getClass().getSimpleName() + " value.");
        return Map.of(kind, value instanceof Enum<?> constant ? constant.name() : value.toString());
    }

    @SuppressWarnings("unchecked")
    private static Object back(Object stored) {
        if (!(stored instanceof Map<?, ?> map)) return stored;
        Map.Entry<String, Object> only = ((Map<String, Object>) map).entrySet().iterator().next();
        Object raw = only.getValue();
        return switch (only.getKey()) {
            case "list" -> ((List<Object>) raw).stream().map(BatchFilters::back).toList();
            case "instant" -> Instant.parse((String) raw);
            case "date" -> LocalDate.parse((String) raw);
            case "datetime" -> LocalDateTime.parse((String) raw);
            case "uuid" -> UUID.fromString((String) raw);
            case "decimal" -> new BigDecimal((String) raw);
            default -> raw;
        };
    }
}

package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.utils.BaobabTimeUtils;
import com.baobab.core.utils.BaobabUuidUtils;
import java.sql.Date;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A child row as the database holds it, so that a save writes only the rows it changes. Values are compared in the
 * form the database stores them; when that is in doubt the row counts as changed, which costs a write and loses nothing.
 */
record StoredChildRow(Map<String, Object> row) {

    UUID id() {
        return (UUID) row.get("id");
    }

    /** Fills what an incoming copy left out of the record's own history, which a save never changes. */
    void keepOrigin(BaobabDocument child) {
        if (child.getOwner() == null) child.setOwner((String) row.get("owner"));
        if (child.getDocstatus() == null && row.get("docstatus") instanceof Number status) child.setDocstatus(status.intValue());
        child.setCreatedAt((Instant) row.get("created_at"));
        child.setCreatedBy((String) row.get("created_by"));
    }

    /** The row is not written, so the document says when and by whom it was really last changed. */
    void keepHistory(BaobabDocument child) {
        child.setModifiedAt((Instant) row.get("modified_at"));
        child.setModifiedBy((String) row.get("modified_by"));
        child.setVersion(version());
    }

    long nextVersion() {
        Long version = version();
        return version == null ? 1 : version + 1;
    }

    private Long version() {
        return row.get("version") instanceof Number number ? number.longValue() : null;
    }

    /** Whether writing these columns and this additional data would leave the row as it is. */
    boolean matches(Map<String, Object> columns, Map<String, Object> additionalData, ObjectMapper mapper) {
        for (Map.Entry<String, Object> column : columns.entrySet()) {
            String name = column.getKey().toLowerCase(Locale.ROOT);
            if (!row.containsKey(name) || !same(row.get(name), column.getValue())) {
                return false;
            }
        }
        return json(additionalData, mapper).equals(StoredChildRow::compareNumbers, json((Map<?, ?>) row.get("additional_data"), mapper));
    }

    static boolean same(Object stored, Object incoming) {
        if (stored == null || incoming == null) {
            return stored == incoming;
        }
        if (stored.equals(incoming)) {
            return true;
        }
        try {
            if (stored instanceof Number) {
                return incoming instanceof Number && decimal(stored).compareTo(decimal(incoming)) == 0;
            }
            if (stored instanceof UUID) {
                return stored.equals(BaobabUuidUtils.toUuid(incoming));
            }
            if (stored instanceof Date date) {
                return date.toLocalDate().equals(incoming instanceof LocalDate day ? day : LocalDate.parse(incoming.toString()));
            }
            if (stored instanceof Timestamp || stored instanceof OffsetDateTime) {
                Instant moment = instant(incoming);
                return moment != null && BaobabTimeUtils.toInstant(stored).truncatedTo(ChronoUnit.MICROS)
                        .equals(moment.truncatedTo(ChronoUnit.MICROS));
            }
        } catch (DateTimeParseException | IllegalArgumentException unreadable) {
            return false;
        }
        return false;
    }

    private static BigDecimal decimal(Object number) {
        return new BigDecimal(number.toString());
    }

    private static Instant instant(Object value) {
        if (value instanceof LocalDateTime local) {
            return local.atZone(ZoneId.systemDefault()).toInstant();
        }
        return value instanceof Instant || value instanceof OffsetDateTime || value instanceof Timestamp
                ? BaobabTimeUtils.toInstant(value) : null;
    }

    /** A key holding nothing reads back the same as a missing one. */
    private static JsonNode json(Map<?, ?> values, ObjectMapper mapper) {
        Map<Object, Object> present = new LinkedHashMap<>(values);
        present.values().removeIf(Objects::isNull);
        // Written and read back, so both sides went through the same serialization.
        try {
            return mapper.readTree(mapper.writeValueAsString(present));
        } catch (JacksonException exception) {
            throw new BaobabPersistenceException("Failed to compare additional_data", exception);
        }
    }

    private static int compareNumbers(JsonNode left, JsonNode right) {
        if (left.equals(right)) {
            return 0;
        }
        return left.isNumber() && right.isNumber() ? left.decimalValue().compareTo(right.decimalValue()) : 1;
    }
}

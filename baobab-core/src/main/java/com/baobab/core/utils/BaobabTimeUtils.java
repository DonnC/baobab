package com.baobab.core.utils;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;

public final class BaobabTimeUtils {

    private BaobabTimeUtils() {
    }

    /** Converts a timestamp as JDBC drivers return it (H2, PostgreSQL) or its ISO text to an Instant. */
    public static Instant toInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        // Baobab writes times in UTC, so a time read back without a zone (such as from a query row) is UTC.
        if (value instanceof java.time.LocalDateTime local) {
            return local.toInstant(java.time.ZoneOffset.UTC);
        }
        String text = value.toString();
        try {
            return Instant.parse(text);
        } catch (java.time.format.DateTimeParseException noZone) {
            return java.time.LocalDateTime.parse(text.replace(' ', 'T')).toInstant(java.time.ZoneOffset.UTC);
        }
    }
}

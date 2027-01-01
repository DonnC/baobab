package com.baobab.core.utils;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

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
        if (value instanceof LocalDateTime local) {
            return local.toInstant(ZoneOffset.UTC);
        }
        String text = value.toString();
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException noZone) {
            return LocalDateTime.parse(text.replace(' ', 'T')).toInstant(ZoneOffset.UTC);
        }
    }
}

package com.baobab.core.stream;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;

/** One event of a stream: its id (ordered), the stream, the workspace it was added in, its data and when. */
public record StreamEvent(String id, String stream, @Nullable String workspace, Map<String, Object> data, Instant at) {

    public @Nullable String text(String key) {
        Object value = data.get(key);
        return value == null ? null : value.toString();
    }

    public @Nullable Long number(String key) {
        Object value = data.get(key);
        if (value instanceof Number number) return number.longValue();
        try {
            return value == null ? null : Long.parseLong(value.toString());
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }
}

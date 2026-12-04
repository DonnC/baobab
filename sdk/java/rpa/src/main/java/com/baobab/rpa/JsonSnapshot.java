package com.baobab.rpa;

import java.util.*;

/** Detached read-only JSON containers, including JSON nulls. No cross-run aliases. */
public final class JsonSnapshot {
    private JsonSnapshot() {}
    @SuppressWarnings("unchecked") public static <T> T copy(T value) {
        if (value instanceof Map<?, ?> map) {
            var snapshot = new LinkedHashMap<String, Object>();
            map.forEach((key, item) -> snapshot.put((String) key, copy(item)));
            return (T) Collections.unmodifiableMap(snapshot);
        }
        if (value instanceof List<?> list) return (T) Collections.unmodifiableList(list.stream().map(JsonSnapshot::copy).toList());
        return value;
    }
}

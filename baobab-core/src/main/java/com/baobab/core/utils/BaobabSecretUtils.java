package com.baobab.core.utils;

import java.util.Map;
import java.util.LinkedHashMap;

/** Shared structural secret masking; free text remains the caller's responsibility. */
public final class BaobabSecretUtils {
    private BaobabSecretUtils() {}
    /** Masks secrets at every depth: request headers sit in a nested map. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> mask(Map<?, ?> values) {
        Map<String, Object> masked = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            String name = key == null ? "" : key.toString();
            String normalized = name.toLowerCase(java.util.Locale.ROOT);
            if (normalized.contains("authorization")
                    || normalized.contains("secret")
                    || normalized.contains("password")
                    || normalized.contains("token")
                    || normalized.contains("cookie")
                    || normalized.contains("api-key")
                    || normalized.contains("apikey")) {
                masked.put(name, "***");
            } else {
                masked.put(name, maskValue(value));
            }
        });
        return masked;
    }

    private static Object maskValue(Object value) {
        if (value instanceof Map<?,?> nested) return mask(nested);
        if (value instanceof Iterable<?> items) {
            var safe = new java.util.ArrayList<Object>();
            for (Object item : items) safe.add(maskValue(item));
            return safe;
        }
        if (value instanceof Object[] items) return java.util.Arrays.stream(items).map(BaobabSecretUtils::maskValue).toList();
        return value;
    }

}

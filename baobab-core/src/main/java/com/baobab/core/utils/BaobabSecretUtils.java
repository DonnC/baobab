package com.baobab.core.utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;

/** Shared secret masking: by key name in structures, and stored or staged Secret values in any text. */
public final class BaobabSecretUtils {
    private BaobabSecretUtils() {}

    /** What {@link #maskText} puts in place of a stored ({@code bsec:}) or staged ({@code bstg:}) Secret value. */
    public static final String SECRET_MASK = "[secret]";
    private static final Pattern SEALED = Pattern.compile("(?:bsec|bstg):v1:[A-Za-z0-9+/=_:.-]+");

    /**
     * Text with every stored or staged Secret value replaced by {@link #SECRET_MASK}, such as a raw SQL result that
     * reads a whole JSON column. Encrypted values cannot be opened without the site key, but never need to leave.
     */
    public static String maskText(String text) {
        return text == null || (!text.contains("bsec:") && !text.contains("bstg:")) ? text : SEALED.matcher(text).replaceAll(SECRET_MASK);
    }
    /** Masks secrets at every depth: request headers sit in a nested map. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> mask(Map<?, ?> values) {
        Map<String, Object> masked = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            String name = key == null ? "" : key.toString();
            String normalized = name.toLowerCase(Locale.ROOT);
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
            var safe = new ArrayList<Object>();
            for (Object item : items) safe.add(maskValue(item));
            return safe;
        }
        if (value instanceof Object[] items) return Arrays.stream(items).map(BaobabSecretUtils::maskValue).toList();
        if (value instanceof String text) return maskText(text);
        return value;
    }

}

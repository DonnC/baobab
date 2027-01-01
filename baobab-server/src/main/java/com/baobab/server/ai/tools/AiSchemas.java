package com.baobab.server.ai.tools;

import com.baobab.core.exception.BaobabValidationException;
import java.util.*;

/** Small helpers for tool input schemas and inputs. */
final class AiSchemas {
    private AiSchemas() {}

    static Map<String, Object> object(List<String> required, Object... properties) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (int i = 0; i < properties.length; i += 2) props.put((String) properties[i], properties[i + 1]);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    static Map<String, Object> string(String description) { return Map.of("type", "string", "description", description); }

    static Map<String, Object> integer(String description) { return Map.of("type", "integer", "description", description); }

    static Map<String, Object> stringList(String description) {
        return Map.of("type", "array", "items", Map.of("type", "string"), "description", description);
    }

    static Map<String, Object> anyObject(String description) {
        return Map.of("type", "object", "description", description, "additionalProperties", true);
    }

    static String text(Map<String, Object> input, String key) {
        Object value = input.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString().trim();
    }

    static String requireText(Map<String, Object> input, String key) {
        String value = text(input, key);
        if (value == null) throw new BaobabValidationException(key + " is required.");
        return value;
    }

    static int number(Map<String, Object> input, String key, int fallback, int max) {
        Object value = input.get(key);
        int n = fallback;
        if (value instanceof Number number) n = number.intValue();
        else if (value != null) try { n = Integer.parseInt(value.toString().trim()); } catch (NumberFormatException ignored) { }
        return Math.max(0, Math.min(n, max));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Map<String, Object> input, String key) {
        Object value = input.get(key);
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }
}

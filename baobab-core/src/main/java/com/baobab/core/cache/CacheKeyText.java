package com.baobab.core.cache;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Writes a cache key as plain values for a site event and reads it back on another server as an equal key. Text,
 * whole numbers, UUIDs, true/false and {@link WorkspaceKey}s of those can travel; for any other key the other servers
 * drop the whole cache instead.
 */
final class CacheKeyText {

    private CacheKeyText() {
    }

    /** The key as plain values, or null when it cannot travel. */
    static @Nullable Map<String, Object> write(Object key) {
        Map<String, Object> out = new LinkedHashMap<>();
        Object inner = key;
        if (key instanceof WorkspaceKey workspaceKey) {
            out.put("w", workspaceKey.workspace());
            inner = workspaceKey.key();
        }
        switch (inner) {
            case String text -> out.put("s", text);
            case Long number -> out.put("l", number.toString());
            case Integer number -> out.put("i", number.toString());
            case UUID id -> out.put("u", id.toString());
            case Boolean flag -> out.put("b", flag.toString());
            default -> {
                return null;
            }
        }
        return out;
    }

    static @Nullable Object read(Map<?, ?> text) {
        Object inner;
        if (text.get("s") instanceof String value) inner = value;
        else if (text.get("l") instanceof String value) inner = Long.valueOf(value);
        else if (text.get("i") instanceof String value) inner = Integer.valueOf(value);
        else if (text.get("u") instanceof String value) inner = UUID.fromString(value);
        else if (text.get("b") instanceof String value) inner = Boolean.valueOf(value);
        else return null;
        return text.get("w") instanceof String workspace ? new WorkspaceKey(workspace, inner) : inner;
    }
}

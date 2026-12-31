package com.baobab.core.siteevent;

import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A short message every server of the site receives: what changed, by id, never the changed data itself.
 *
 * @param topic      what it is about, such as {@code billing.rates-changed}
 * @param workspace  the workspace it was sent from, or null for the whole site
 * @param data       small plain values: ids, names, counts
 * @param fromHere   true on the server that sent it
 * @param sentAt     when it was sent
 */
public record SiteEvent(String topic, @Nullable String workspace, Map<String, Object> data, boolean fromHere, Instant sentAt) {

    public @Nullable String text(String key) {
        Object value = data.get(key);
        return value == null ? null : value.toString();
    }
}

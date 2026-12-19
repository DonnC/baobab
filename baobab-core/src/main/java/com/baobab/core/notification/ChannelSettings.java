package com.baobab.core.notification;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import com.baobab.core.exception.BaobabNotificationException;

import java.util.Map;

/** A Notification Channel's settings for its provider: the JSON values and the decrypted secret. */
@NullMarked
public record ChannelSettings(String channel, Map<String, Object> values, @Nullable String secret) {
    public ChannelSettings {
        values = values == null ? Map.of() : Map.copyOf(values);
    }

    public @Nullable String text(String key) {
        Object value = values.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString().trim();
    }

    public String text(String key, String fallback) {
        String value = text(key);
        return value == null ? fallback : value;
    }

    public String required(String key) {
        String value = text(key);
        if (value == null)
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS,
                    "Channel " + channel + " needs the setting \"" + key + "\".");
        return value;
    }

    public int number(String key, int fallback) {
        String value = text(key);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_SETTINGS,
                    "Channel " + channel + ": \"" + key + "\" must be a whole number.");
        }
    }

    public boolean flag(String key, boolean fallback) {
        String value = text(key);
        return value == null ? fallback : Boolean.parseBoolean(value) || "1".equals(value);
    }
}

package com.baobab.core.realtime;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public record RealtimeMessage(
        String category,
        String title,
        String message,
        String actionUrl,
        String documentType,
        String documentName,
        Instant createdAt,
        Map<String, Object> payload
) {
    public RealtimeMessage {
        createdAt = createdAt == null ? Instant.now() : createdAt;
        if (payload == null) {
            payload = Map.of();
        } else {
            Map<String, Object> sanitized = new LinkedHashMap<>();
            payload.forEach((key, value) -> {
                if (value != null) {
                    sanitized.put(key, value);
                }
            });
            payload = Map.copyOf(sanitized);
        }
    }
}

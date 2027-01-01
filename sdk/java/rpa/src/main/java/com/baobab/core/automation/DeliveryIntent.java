package com.baobab.core.automation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record DeliveryIntent(String key, String destination, Map<String, Object> payload) {
    public DeliveryIntent {
        if (key == null || !key.matches("[a-zA-Z0-9_.-]{1,120}") || destination == null || destination.isBlank())
            throw new IllegalArgumentException("Delivery key and destination required");
        payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }
}

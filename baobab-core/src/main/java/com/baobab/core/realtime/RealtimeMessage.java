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

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String category;
        private String title;
        private String message;
        private String actionUrl;
        private String documentType;
        private String documentName;
        private Instant createdAt;
        private Map<String, Object> payload;

        private Builder() {
        }

        public Builder category(String category) {
            this.category = category;
            return this;
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder message(String message) {
            this.message = message;
            return this;
        }

        public Builder actionUrl(String actionUrl) {
            this.actionUrl = actionUrl;
            return this;
        }

        public Builder documentType(String documentType) {
            this.documentType = documentType;
            return this;
        }

        public Builder documentName(String documentName) {
            this.documentName = documentName;
            return this;
        }

        public Builder createdAt(Instant createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder payload(Map<String, Object> payload) {
            this.payload = payload;
            return this;
        }

        public RealtimeMessage build() {
            return new RealtimeMessage(
                    category,
                    title,
                    message,
                    actionUrl,
                    documentType,
                    documentName,
                    createdAt,
                    payload);
        }
    }
}

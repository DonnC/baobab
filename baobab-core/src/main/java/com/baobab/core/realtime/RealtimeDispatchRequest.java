package com.baobab.core.realtime;

import com.baobab.core.document.BaobabDocument;

import java.util.LinkedHashMap;
import java.util.Map;

public final class RealtimeDispatchRequest {

    private final String userId;
    private final String tenantId;
    private final String destination;
    private final String category;
    private final String title;
    private final String message;
    private final String actionUrl;
    private final BaobabDocument document;
    private final Map<String, Object> payload;

    private RealtimeDispatchRequest(Builder builder) {
        this.userId = builder.userId;
        this.tenantId = builder.tenantId;
        this.destination = builder.destination;
        this.category = builder.category;
        this.title = builder.title;
        this.message = builder.message;
        this.actionUrl = builder.actionUrl;
        this.document = builder.document;
        this.payload = sanitizePayload(builder.payload);
    }

    public static Builder builder() {
        return new Builder();
    }

    public String userId() {
        return userId;
    }

    public String tenantId() {
        return tenantId;
    }

    public String destination() {
        return destination;
    }

    public String category() {
        return category;
    }

    public String title() {
        return title;
    }

    public String message() {
        return message;
    }

    public String actionUrl() {
        return actionUrl;
    }

    public BaobabDocument document() {
        return document;
    }

    public Map<String, Object> payload() {
        return payload;
    }

    private Map<String, Object> sanitizePayload(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        payload.forEach((key, value) -> {
            if (key != null && !key.isBlank() && value != null) {
                sanitized.put(key, value);
            }
        });
        return Map.copyOf(sanitized);
    }

    public static final class Builder {
        private String userId;
        private String tenantId;
        private String destination;
        private String category;
        private String title;
        private String message;
        private String actionUrl;
        private BaobabDocument document;
        private Map<String, Object> payload;

        private Builder() {
        }

        public Builder userId(String userId) {
            this.userId = userId;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder destination(String destination) {
            this.destination = destination;
            return this;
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

        public Builder document(BaobabDocument document) {
            this.document = document;
            return this;
        }

        public Builder payload(Map<String, Object> payload) {
            this.payload = payload;
            return this;
        }

        public RealtimeDispatchRequest build() {
            return new RealtimeDispatchRequest(this);
        }
    }
}

package com.baobab.core.metadata;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum FieldStorage {
    SYSTEM,
    PHYSICAL,
    JSONB;

    @JsonCreator
    public static FieldStorage fromValue(String value) {
        return value == null ? null : FieldStorage.valueOf(value.trim().toUpperCase());
    }

    @JsonValue
    public String toValue() {
        return name().toLowerCase();
    }
}


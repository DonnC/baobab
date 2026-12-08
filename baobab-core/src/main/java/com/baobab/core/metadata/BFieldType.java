package com.baobab.core.metadata;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum BFieldType {
    DATA,
    TEXT,
    SELECT,
    INT,
    FLOAT,
    DATE,
    DATETIME,
    LINK,
    TABLE,
    CURRENCY,
    BOOLEAN,
    TEXTEDITOR,
    CHECK,
    /** Stored encrypted; never returned, listed, filtered, exported or kept in Version history. */
    SECRET;

    @JsonCreator
    public static BFieldType fromValue(String value) {
        return value == null ? null : BFieldType.valueOf(value.trim().toUpperCase());
    }

    @JsonValue
    public String toValue() {
        return name().toLowerCase();
    }
}

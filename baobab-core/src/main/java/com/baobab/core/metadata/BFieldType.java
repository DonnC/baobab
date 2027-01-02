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
    SECRET,
    /** Several values from the field's options, stored as a JSON list of strings. */
    MULTISELECT,
    /** A number shown with a % sign (12.5 means 12.5%), kept with its decimal places like Float. */
    PERCENT,
    /** A length of time in whole seconds, shown as 1d 2h 30m (see {@code BaobabDurations}). */
    DURATION;

    /** Types that hold a number: totals, comparisons, number filters and charts use them. */
    public boolean isNumber() {
        return this == INT || this == FLOAT || this == CURRENCY || this == PERCENT || this == DURATION;
    }

    /** Number types kept as decimals with a precision (Float, Currency, Percent); Int and Duration are whole. */
    public boolean keepsDecimals() {
        return this == FLOAT || this == CURRENCY || this == PERCENT;
    }

    @JsonCreator
    public static BFieldType fromValue(String value) {
        return value == null ? null : BFieldType.valueOf(value.trim().toUpperCase());
    }

    @JsonValue
    public String toValue() {
        return name().toLowerCase();
    }
}

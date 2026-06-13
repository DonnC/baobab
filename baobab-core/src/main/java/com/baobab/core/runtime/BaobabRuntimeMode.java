package com.baobab.core.runtime;

import com.baobab.core.exception.BaobabConfigurationException;

import java.util.Locale;

public enum BaobabRuntimeMode {
    BUILDER,
    LIVE;

    public static BaobabRuntimeMode from(String value) {
        if (value == null || value.isBlank()) {
            return BUILDER;
        }
        String normalized = value.trim().replace('-', '_').toUpperCase(Locale.ROOT);
        try {
            return BaobabRuntimeMode.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new BaobabConfigurationException("Unsupported Baobab runtime mode: " + value);
        }
    }

    public boolean allowsAuthoringMutation() {
        return this == BUILDER;
    }

    public String wireValue() {
        return name().toLowerCase(Locale.ROOT);
    }
}

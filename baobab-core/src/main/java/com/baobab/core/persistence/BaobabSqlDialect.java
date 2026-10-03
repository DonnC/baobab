package com.baobab.core.persistence;

import java.util.Locale;

/**
 * Small SQL dialect helper for the few places where Baobab emits database-specific SQL.
 */
public enum BaobabSqlDialect {
    POSTGRESQL,
    H2;

    /** Liquibase quotes mixed-case PostgreSQL document tables; H2 uses its existing folding rules. */
    public String tableName(String name) {
        if (name == null || !name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new com.baobab.core.exception.BaobabConfigurationException("Invalid document table identifier");
        }
        return this == POSTGRESQL ? "\"" + name + "\"" : name;
    }

    public String jsonParameter() { return this == POSTGRESQL ? "CAST(? AS jsonb)" : "?"; }

    public Object jdbcValue(Object value) {
        return this == POSTGRESQL && value instanceof java.time.Instant instant
                ? instant.atOffset(java.time.ZoneOffset.UTC) : value;
    }

    public static BaobabSqlDialect fromShortName(String shortName) {
        if (shortName == null || shortName.isBlank()) {
            return POSTGRESQL;
        }
        String normalized = shortName.trim().toLowerCase(Locale.ROOT);
        if ("h2".equals(normalized)) {
            return H2;
        }
        return POSTGRESQL;
    }

    public String jsonTextExpression(String tableAlias, String fieldname) {
        String qualifiedAdditionalData = tableAlias == null || tableAlias.isBlank()
                ? "additional_data"
                : tableAlias + ".additional_data";
        return switch (this) {
            case H2 -> "JSON_VALUE(" + qualifiedAdditionalData + ", '$." + fieldname + "')";
            case POSTGRESQL -> qualifiedAdditionalData + " ->> '" + fieldname + "'";
        };
    }
}

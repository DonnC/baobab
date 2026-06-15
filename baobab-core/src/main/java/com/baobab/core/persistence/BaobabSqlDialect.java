package com.baobab.core.persistence;

import java.util.Locale;

/**
 * Small SQL dialect helper for the few places where Baobab emits database-specific SQL.
 */
public enum BaobabSqlDialect {
    POSTGRESQL,
    H2;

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

package com.baobab.core.persistence;

import com.baobab.core.exception.BaobabConfigurationException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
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
            throw new BaobabConfigurationException("Invalid document table identifier");
        }
        return this == POSTGRESQL ? "\"" + name + "\"" : name;
    }

    public String jsonParameter() { return this == POSTGRESQL ? "CAST(? AS jsonb)" : "?"; }

    public Object jdbcValue(Object value) {
        return this == POSTGRESQL && value instanceof Instant instant
                ? instant.atOffset(ZoneOffset.UTC) : value;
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

    /**
     * Prepares a database for the SQL this dialect emits: on H2, registers the JSON function that
     * {@link #jsonTextExpression} calls. Safe to repeat.
     */
    public void prepare(Connection connection) throws SQLException {
        if (this != H2) return;
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE ALIAS IF NOT EXISTS " + H2JsonFunctions.TEXT + " DETERMINISTIC FOR \""
                    + H2JsonFunctions.class.getName() + ".text\"");
        }
    }

    public String jsonTextExpression(String tableAlias, String fieldname) {
        String qualifiedAdditionalData = tableAlias == null || tableAlias.isBlank()
                ? "additional_data"
                : tableAlias + ".additional_data";
        return switch (this) {
            case H2 -> H2JsonFunctions.TEXT + "(" + qualifiedAdditionalData + ", '" + fieldname + "')";
            case POSTGRESQL -> qualifiedAdditionalData + " ->> '" + fieldname + "'";
        };
    }
}

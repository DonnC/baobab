package com.baobab.core.persistence;

public enum SqlFilterOperator {
    EQ("="),
    LIKE("LIKE"),
    GT(">"),
    GTE(">="),
    LT("<"),
    LTE("<=");

    private final String sqlSymbol;

    SqlFilterOperator(String sqlSymbol) {
        this.sqlSymbol = sqlSymbol;
    }

    public String sqlSymbol() {
        return sqlSymbol;
    }
}


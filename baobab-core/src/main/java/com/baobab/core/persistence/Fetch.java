package com.baobab.core.persistence;

public record Fetch(String field, boolean isTable) {
    public static Fetch link(String field) {
        return new Fetch(field, false);
    }

    public static Fetch table(String field) {
        return new Fetch(field, true);
    }
}

package com.baobab.core.schema;

/**
 * Minimal field subset consumed from Vant Flow's document schema.
 */
public record VantField(
        String id,
        String fieldname,
        String fieldtype,
        String label,
        boolean mandatory,
        Object defaultValue,
        String options,
        String description
) {
}

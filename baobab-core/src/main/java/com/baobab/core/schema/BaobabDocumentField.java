package com.baobab.core.schema;

import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.FieldStorage;

/**
 * Backend-focused field specification derived from a Vant-authored field.
 */
public record BaobabDocumentField(
        String fieldId,
        String fieldname,
        String label,
        String vantFieldType,
        BFieldType baobabFieldType,
        String javaType,
        FieldStorage storage,
        boolean required,
        Object defaultValue,
        String options,
        String description
) {
}

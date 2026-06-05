package com.baobab.core.schema;

import java.util.List;

/**
 * Baobab-specific wrapper schema that stays in sync with an upstream Vant
 * document definition while adding backend generation details.
 */
public record BaobabDocumentSchema(
        String documentType,
        String module,
        String tableName,
        List<BaobabDocumentField> fields
) {
}

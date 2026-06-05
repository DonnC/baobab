package com.baobab.core.schema;

import java.util.List;

/**
 * Minimal Java-side view of the Vant Flow document schema used as generator input.
 *
 * <p>Baobab intentionally keeps the upstream Vant schema intact for UI authoring
 * and rendering. This model exists so the core can interpret the parts it needs
 * for backend generation without forking Vant's runtime contract.</p>
 */
public record VantDocumentDefinition(
        String name,
        String module,
        List<VantSection> sections
) {
}

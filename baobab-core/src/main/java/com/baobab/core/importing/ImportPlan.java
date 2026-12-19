package com.baobab.core.importing;

import java.util.List;
import java.util.Map;

/** Versioned row boundary; a future format may group main and child writes in one transaction. */
public record ImportPlan(int formatVersion, List<RecordWrite> writes) {
    public ImportPlan {
        if (formatVersion != 1 || writes == null || writes.size() != 1)
            throw new IllegalArgumentException("Import format 1 requires exactly one main record");
        writes = List.copyOf(writes);
    }
    public record RecordWrite(String document, String targetId, Long expectedVersion, Map<String, Object> values) {}
}

package com.baobab.core.schema;

import java.util.List;

public record VantSection(
        String id,
        String label,
        List<VantColumn> columns
) {
}

package com.baobab.core.schema;

import java.util.List;

public record VantColumn(
        String id,
        List<VantField> fields
) {
}

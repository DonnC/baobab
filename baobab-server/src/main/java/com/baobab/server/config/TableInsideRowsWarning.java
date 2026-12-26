package com.baobab.server.config;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Warns at startup about document types whose table rows have a table of their own. Such types load (they may come
 * from an app or predate the check), but saves that carry rows inside rows are refused, because those are not stored.
 */
@Component
class TableInsideRowsWarning {
    private static final Logger log = LoggerFactory.getLogger(TableInsideRowsWarning.class);
    private final BResourceRegistry registry;

    TableInsideRowsWarning(BResourceRegistry registry) {
        this.registry = registry;
    }

    @EventListener(ApplicationReadyEvent.class)
    void warn() {
        for (BResourceDefinition definition : registry.listAll()) {
            for (BFieldDefinition field : definition.fields()) {
                if (field.fieldtype() != BFieldType.TABLE || field.options() == null || field.options().isBlank()) continue;
                registry.find(field.options().trim())
                        .filter(rows -> rows.fields().stream().anyMatch(inner -> inner.fieldtype() == BFieldType.TABLE))
                        .ifPresent(rows -> log.warn("{}.{} uses {} for its rows, which has a table of its own. A table inside "
                                + "table rows is not supported yet: saves that carry such rows are refused. Remove the inner table.",
                                definition.resourceName(), field.fieldname(), rows.resourceName()));
            }
        }
    }
}

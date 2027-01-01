package com.baobab.server.relations;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.BaobabRecordStage;
import com.baobab.core.workflow.WorkflowDefinition;
import com.baobab.server.workflow.WorkflowCatalog;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/** A record's stage from its workflow: the state it holds and that state's kind, read from the record and the cached definition. */
@Component
public class WorkflowRecordStage implements BaobabRecordStage {
    private final WorkflowCatalog catalog;

    public WorkflowRecordStage(WorkflowCatalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public Optional<Stage> stage(String documentType, BaobabDocument record) {
        return catalog.forDocument(documentType).map(WorkflowCatalog.Published::definition).flatMap(definition -> {
            Object value = record.fieldValue(definition.stateField());
            if (value == null || value.toString().isBlank()) return Optional.empty();
            String state = value.toString().trim();
            String kind = definition.state(state).map(WorkflowDefinition.State::kind)
                    .map(found -> found.name().toLowerCase(Locale.ROOT)).orElse(null);
            return Optional.of(new Stage(state, kind));
        });
    }
}

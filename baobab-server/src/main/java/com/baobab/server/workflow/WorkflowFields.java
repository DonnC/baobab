package com.baobab.server.workflow;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.workflow.WorkflowDefinition;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Gives every document with a workflow its state field and turns on change and view tracking. The state is kept in the
 * record's JSON data, so adding a workflow never changes a table: it works on any app's document, without a design
 * change. The document's own files stay as they are; the rule holds again whenever its design is saved.
 */
@Component
@Order(190)
class WorkflowFields implements ApplicationRunner {
    static final String LABEL = "Approval";

    private final WorkflowCatalog catalog;

    WorkflowFields(WorkflowCatalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (var file : catalog.files()) {
            String document = file.role().path("document").asString("").trim();
            if (document.isEmpty()) continue;
            catalog.requireFields(document, file.role().path("state_field").asString(WorkflowDefinition.DEFAULT_STATE_FIELD).trim());
        }
    }

    static BFieldDefinition stateField(String fieldname) {
        return new BFieldDefinition("baobab-workflow-" + fieldname, fieldname, LABEL, BFieldType.DATA, FieldStorage.JSONB,
                false, null, false, true, null, false, null, true);
    }
}

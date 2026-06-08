package com.baobab.core.metadata;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BResourceDefinitionTest {

    @Test
    void shouldClassifyPhysicalAndJsonbFieldsFromMetadata() {
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-{YYYY}-{#####}",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false, null, false, false)
                )
        );

        assertThat(definition.physicalFields()).extracting(BFieldDefinition::fieldname).containsExactly("subject");
        assertThat(definition.jsonbFields()).extracting(BFieldDefinition::fieldname).containsExactly("description");
    }
}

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

    @Test
    void indexesOverSeveralFieldsAreCheckedAndKeptThroughCopies() {
        BResourceDefinition definition = new BResourceDefinition("Stint", "Stint", "Example", "tabStint", true, "hash", false,
                List.of(new BFieldDefinition("stint-unit", "unit", "Unit", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, false, false),
                        new BFieldDefinition("stint-to", "to_date", "To", BFieldType.DATE, FieldStorage.PHYSICAL, false, null, false, false)));
        BResourceDefinition indexed = definition.withIndexes(List.of(new BIndexDefinition(List.of("unit", "to_date"))));
        assertThat(indexed.indexes()).hasSize(1);
        assertThat(indexed.withTracking().indexes()).isEqualTo(indexed.indexes());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> definition.withIndexes(List.of(new BIndexDefinition(List.of("unit")))))
                .hasMessageContaining("2 to 4 fields");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> definition.withIndexes(List.of(new BIndexDefinition(List.of("unit", "missing")))))
                .hasMessageContaining("missing, which is not a field");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> definition.withIndexes(List.of(
                        new BIndexDefinition(List.of("unit", "to_date")), new BIndexDefinition(List.of("unit", "to_date")))))
                .hasMessageContaining("declared twice");
    }
}

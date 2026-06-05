package com.baobab.core.schema;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabVantSchemaInterpreterTest {

    @Test
    void shouldInterpretVantFieldsIntoBaobabDocumentSchema() {
        VantDocumentDefinition vantDocument = new VantDocumentDefinition(
                "Task",
                "task",
                List.of(new VantSection(
                        "sec-1",
                        "Main",
                        List.of(new VantColumn(
                                "col-1",
                                List.of(
                                        new VantField("f-1", "subject", "Data", "Subject", true, null, null, null),
                                        new VantField("f-2", "priority", "Select", "Priority", false, "Medium", "Low\nMedium\nHigh", null),
                                        new VantField("f-3", "due_date", "Date", "Due Date", false, null, null, null),
                                        new VantField("f-4", "watchers", "Table", "Watchers", false, null, null, null),
                                        new VantField("f-5", "refresh_button", "Button", "Refresh", false, null, null, null)
                                )
                        ))
                ))
        );

        BaobabDocumentSchema schema = new BaobabVantSchemaInterpreter().interpret(vantDocument);

        assertThat(schema.documentType()).isEqualTo("Task");
        assertThat(schema.fields()).extracting(BaobabDocumentField::fieldname)
                .containsExactly("subject", "priority", "due_date", "watchers");
        assertThat(schema.fields().get(0).javaType()).isEqualTo("String");
        assertThat(schema.fields().get(1).defaultValue()).isEqualTo("Medium");
        assertThat(schema.fields().get(2).javaType()).isEqualTo("LocalDate");
        assertThat(schema.fields().get(3).javaType()).isEqualTo("List<Map<String, Object>>");
        assertThat(schema.fields().get(3).storage()).isEqualTo(com.baobab.core.metadata.FieldStorage.JSONB);
    }
}

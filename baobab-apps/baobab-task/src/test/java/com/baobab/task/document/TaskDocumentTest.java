package com.baobab.task.document;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class TaskDocumentTest {

    @Test
    void shouldKeepPhysicalFieldsOnPojoAndDynamicFieldsInJsonbMap() {
        Task task = new Task();
        task.setSubject("Prepare collections report");
        task.setStatus("Open");
        task.setPriority("High");
        task.setDueDate(LocalDate.of(2026, 5, 28));
        task.setAssignedTo("manager@example.com");
        task.setDescription("Validate month-end inputs");

        assertThat(task.getData())
                .containsEntry("description", "Validate month-end inputs")
                .containsEntry("assigned_to", "manager@example.com");
        assertThat(task.getData()).doesNotContainKey("subject");
        assertThat(task.getSubject()).isEqualTo("Prepare collections report");
        assertThat(task.getDueDate()).isEqualTo(LocalDate.of(2026, 5, 28));
        assertThat(task.getAssignedTo()).isEqualTo("manager@example.com");
    }
}

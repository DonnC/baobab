package com.baobab.task.document;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TaskDocumentTest {

    @Test
    void shouldSyncTypedFieldsIntoDynamicDataAndBack() {
        Task task = new Task();
        task.setSubject("Prepare collections report");
        task.setStatus("Open");
        task.setPriority("High");
        task.setDueDate(LocalDate.of(2026, 5, 28));
        task.setAssignedTo("manager@example.com");
        task.syncDataFromTypedFields();

        assertThat(task.getData())
                .containsEntry("subject", "Prepare collections report")
                .containsEntry("assigned_to", "manager@example.com");

        Task loaded = new Task();
        loaded.setAdditionalData(Map.<String, Object>of(
                "subject", "Loaded task",
                "status", "Draft",
                "priority", "Medium",
                "due_date", "2026-05-29",
                "assigned_to", "ops@example.com"
        ));
        loaded.syncTypedFieldsFromData();

        assertThat(loaded.getSubject()).isEqualTo("Loaded task");
        assertThat(loaded.getDueDate()).isEqualTo(LocalDate.of(2026, 5, 29));
        assertThat(loaded.getAssignedTo()).isEqualTo("ops@example.com");
    }
}

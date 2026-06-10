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
        task.setCompletionArtifactUrl("s3://banking/tasks/evidence.txt");
        SubTaskItem subTaskItem = new SubTaskItem();
        subTaskItem.setTitle("Review branch pack");
        subTaskItem.setAssignedTo("analyst@example.com");
        task.getSubTaskItems().add(subTaskItem);

        assertThat(task.getData())
                .containsEntry("description", "Validate month-end inputs")
                .containsEntry("assigned_to", "manager@example.com")
                .containsEntry("completion_artifact_url", "s3://banking/tasks/evidence.txt");
        assertThat(task.getData()).doesNotContainKey("subject");
        assertThat(task.getSubject()).isEqualTo("Prepare collections report");
        assertThat(task.getDueDate()).isEqualTo(LocalDate.of(2026, 5, 28));
        assertThat(task.getAssignedTo()).isEqualTo("manager@example.com");
        assertThat(task.getSubTaskItems()).hasSize(1);
        assertThat(task.getSubTaskItems().get(0).getTitle()).isEqualTo("Review branch pack");
    }
}

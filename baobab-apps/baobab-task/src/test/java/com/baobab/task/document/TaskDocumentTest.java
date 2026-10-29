package com.baobab.task.document;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TaskDocumentTest {

    @Test
    void shouldKeepPhysicalFieldsOnPojoAndDynamicFieldsInJsonbMap() {
        UUID assignedUserId = UUID.randomUUID();
        UUID subTaskAssignedUserId = UUID.randomUUID();
        Task task = new Task();
        task.setSubject("Prepare collections report");
        task.setStatus("Open");
        task.setPriority("High");
        task.setDueDate(LocalDate.of(2026, 5, 28));
        task.setAssignedTo(assignedUserId);
        task.setDescription("Validate month-end inputs");
        task.setCompletionArtifactUrl("s3://evidence/tasks/evidence.txt");
        SubTaskItem subTaskItem = new SubTaskItem();
        subTaskItem.setTitle("Review branch pack");
        subTaskItem.setAssignedTo(subTaskAssignedUserId);
        task.getSubTaskItems().add(subTaskItem);

        assertThat(task.getData())
                .containsEntry("description", "Validate month-end inputs")
                .containsEntry("completion_artifact_url", "s3://evidence/tasks/evidence.txt");
        assertThat(task.getData()).doesNotContainKeys("subject", "assigned_to");
        assertThat(task.getSubject()).isEqualTo("Prepare collections report");
        assertThat(task.getDueDate()).isEqualTo(LocalDate.of(2026, 5, 28));
        assertThat(task.getAssignedTo()).isEqualTo(assignedUserId);
        assertThat(task.getSubTaskItems()).hasSize(1);
        assertThat(task.getSubTaskItems().get(0).getTitle()).isEqualTo("Review branch pack");
        assertThat(task.getSubTaskItems().get(0).getAssignedTo()).isEqualTo(subTaskAssignedUserId);
    }
}

package com.baobab.task.document;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

class ProjectTimesheetDocumentTest {

    @Test
    void shouldKeepProjectPhysicalFieldsOffTheDynamicMap() {
        Project p = new Project();
        p.setProjectName("ERP Upgrade");
        p.setStatus("Active");
        p.setStartDate(LocalDate.of(2026, 1, 1));
        p.setDescription("Core modernization");
        Task task = new Task();
        UUID taskId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        task.setId(taskId);
        task.setName("TSK-2026-00001");
        p.setTask(taskId);
        p.setTaskDoc(task);

        assertThat(p.getData())
                .containsEntry("description", "Core modernization")
                .doesNotContainKeys("project_name", "status", "start_date", "task");
        assertThat(p.getProjectName()).isEqualTo("ERP Upgrade");
        assertThat(p.getStartDate()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(p.getTask()).isEqualTo(taskId);
        assertThat(p.getTaskDoc()).isSameAs(task);
    }

    @Test
    void shouldKeepTimesheetNotesInJsonbMap() {
        Timesheet t = new Timesheet();
        UUID projectId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        UUID taskId = UUID.fromString("66666666-6666-6666-6666-666666666666");
        t.setUserId("user1");
        t.setProject(projectId);
        t.setTask(taskId);
        t.setHours(BigDecimal.valueOf(4.5));
        t.setLogDate(LocalDate.of(2026, 1, 15));
        t.setNotes("Worked on reconciliation");

        assertThat(t.getData()).containsEntry("notes", "Worked on reconciliation");
        assertThat(t.getData()).doesNotContainKey("hours");
        assertThat(t.getHours()).isEqualByComparingTo(BigDecimal.valueOf(4.5));
        assertThat(t.getLogDate()).isEqualTo(LocalDate.of(2026, 1, 15));
    }
}

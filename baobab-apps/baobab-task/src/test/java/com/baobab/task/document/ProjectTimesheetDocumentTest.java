package com.baobab.task.document;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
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
        task.setName("TSK-2026-00001");
        p.setTask(task.getName());
        p.setTaskDoc(task);

        assertThat(p.getData())
                .containsEntry("description", "Core modernization")
                .doesNotContainKeys("project_name", "status", "start_date", "task");
        assertThat(p.getProjectName()).isEqualTo("ERP Upgrade");
        assertThat(p.getStartDate()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(p.getTask()).isEqualTo("TSK-2026-00001");
        assertThat(p.getTaskDoc()).isSameAs(task);
    }

    @Test
    void shouldKeepTimesheetNotesInJsonbMap() {
        Timesheet t = new Timesheet();
        t.setUserId("user1");
        t.setProject("P-01");
        t.setTask("T-01");
        t.setHours(4.5);
        t.setLogDate(LocalDate.of(2026, 1, 15));
        t.setNotes("Worked on reconciliation");

        assertThat(t.getData()).containsEntry("notes", "Worked on reconciliation");
        assertThat(t.getData()).doesNotContainKey("hours");
        assertThat(t.getHours()).isEqualTo(4.5);
        assertThat(t.getLogDate()).isEqualTo(LocalDate.of(2026, 1, 15));
    }
}

package com.baobab.task.document;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class ProjectTimesheetDocumentTest {

    @Test
    void shouldSyncProjectFields() {
        Project p = new Project();
        p.setProjectName("ERP Upgrade");
        p.setStatus("Active");
        p.setStartDate(LocalDate.of(2026, 1, 1));
        p.syncDataFromTypedFields();

        assertThat(p.getData())
                .containsEntry("project_name", "ERP Upgrade")
                .containsEntry("status", "Active")
                .containsEntry("start_date", LocalDate.of(2026, 1, 1));

        Project loaded = new Project();
        loaded.setData(Map.<String, Object>of(
                "project_name", "New Website",
                "status", "Completed",
                "start_date", "2026-02-01"));
        loaded.syncTypedFieldsFromData();

        assertThat(loaded.getProjectName()).isEqualTo("New Website");
        assertThat(loaded.getStartDate()).isEqualTo(LocalDate.of(2026, 2, 1));
    }

    @Test
    void shouldSyncTimesheetFields() {
        Timesheet t = new Timesheet();
        t.setUserId("user1");
        t.setProject("P-01");
        t.setTask("T-01");
        t.setHours(4.5);
        t.setLogDate(LocalDate.of(2026, 1, 15));
        t.syncDataFromTypedFields();

        assertThat(t.getData()).containsEntry("hours", 4.5);

        Timesheet loaded = new Timesheet();
        loaded.setData(Map.<String, Object>of(
                "user_id", "user2",
                "hours", "8.0",
                "log_date", "2026-03-01"));
        loaded.syncTypedFieldsFromData();

        assertThat(loaded.getUserId()).isEqualTo("user2");
        assertThat(loaded.getHours()).isEqualTo(8.0);
    }
}

package com.baobab.task.service;

import com.baobab.core.Baobab;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.task.document.Task;
import com.baobab.task.notification.TaskNotifications;
import com.baobab.test.BaobabAppTest;
import com.baobab.core.security.TenantContext;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.task.document.Project;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/** Activating a project is one unit of work, also when Java code calls it directly. */
@BaobabAppTest
class ProjectActivationTest {
    @Autowired ProjectService projects;
    @Autowired HookManager hooks;
    @Autowired JdbcTemplate jdbc;
    @Autowired TaskService tasks;

    @Test
    void aRefusedActivationKeepsNoFirstTask() {
        TenantContext.runAs(TenantContext.system("default"), () -> {
            Project p = new Project();
            p.setProjectName("activation-refused");
            p.setStatus("Planning");
            p.setStartDate(LocalDate.of(2026, 1, 5));
            projects.save(p);
            hooks.register("Project", HookEvent.BEFORE_VALIDATE, (doc, ctx) -> {
                if (doc.getName().equals("activation-refused") && "Active".equals(((Project) doc).getStatus()))
                    throw new BaobabValidationException("Refused");
            });
            long before = jdbc.queryForObject("SELECT COUNT(*) FROM tabTask WHERE project = ?", Long.class, p.getId());
            assertThatThrownBy(() -> projects.activate(p, "someone")).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tabTask WHERE project = ?", Long.class, p.getId())).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT status FROM tabProject WHERE name = 'activation-refused'", String.class)).isEqualTo("Planning");
        });
    }

    @Test
    void everyoneWithATaskOnTheProjectGetsAPopUpWithAButtonToIt() {
        TenantContext.runAs(TenantContext.system("default"), () -> {
            Project p = new Project();
            p.setProjectName("activation-team");
            p.setStatus("Planning");
            p.setStartDate(LocalDate.of(2026, 1, 5));
            projects.save(p);
            UUID admin = Baobab.get("User", "admin@baobab.local").orElseThrow().getId();
            for (String subject : List.of("Draw up the plan", "Book the venue")) {
                Task task = new Task();
                task.setSubject(subject);
                task.setStatus("Open");
                task.setPriority("Medium");
                task.setDueDate(LocalDate.of(2026, 2, 1));
                task.setProject(p.getId());
                task.setAssignedTo(admin);
                tasks.save(task);
            }

            Project active = projects.activate(p, "someone");

            List<Map<String, Object>> sent = Baobab.query("Notification").select("name", "action_url")
                    .where("event", "=", TaskNotifications.PROJECT_TEAM)
                    .where("reference_name", "=", active.getName()).rows();
            assertThat(sent).hasSize(1);
            assertThat(String.valueOf(sent.getFirst().get("action_url"))).endsWith(active.getName());
            Map<String, Object> data = BaobabJsonUtils.toMap(String.valueOf(
                    Baobab.get("Notification", String.valueOf(sent.getFirst().get("name"))).orElseThrow().fieldValue("data_json")));
            assertThat(data).containsEntry("display", "dialog").containsEntry("action_label", "Open project");
            // Two tasks, one person: one recipient.
            assertThat(String.valueOf(Baobab.get("Notification", String.valueOf(sent.getFirst().get("name"))).orElseThrow()
                    .fieldValue("recipients"))).containsOnlyOnce("admin@baobab.local");
        });
    }
}

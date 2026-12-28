package com.baobab.task.service;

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
import static org.assertj.core.api.Assertions.*;

/** Activating a project is one unit of work, also when Java code calls it directly. */
@BaobabAppTest
class ProjectActivationTest {
    @Autowired ProjectService projects;
    @Autowired HookManager hooks;
    @Autowired JdbcTemplate jdbc;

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
}

package com.baobab.server.config;

import com.baobab.core.document.ScheduledJob;
import com.baobab.core.job.ScheduledJobRunner;
import com.baobab.core.job.ScheduledJobService;
import com.baobab.core.metrics.SystemMetricService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

// Ticks are driven by the test, not the scheduler.
@SpringBootTest(properties = "baobab.scheduling.enabled=false")
@ActiveProfiles("test")
class ScheduledJobsIntegrationTest {

    private static final String RETENTION = "exceptionLogRetention.purgeExpiredLogs";

    @Autowired
    private ScheduledJobService scheduledJobService;

    @Autowired
    private ScheduledJobRegistrar registrar;

    @Autowired
    private ScheduledJobRunner runner;

    @Autowired
    private SystemMetricService systemMetricService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private com.baobab.core.job.JobManager jobManager;

    @Autowired
    private com.baobab.core.job.BackgroundJobService backgroundJobService;

    @Autowired
    private com.baobab.core.service.BaobabExceptionLogger exceptionLogger;

    @Autowired
    private com.baobab.core.service.ClientScriptService clientScriptService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private ScheduledJob job(String name) {
        return TenantContext.callAs(TenantContext.system(null),
                () -> scheduledJobService.getDocument(BaobabConstants.Resources.SCHEDULED_JOB, name).orElseThrow());
    }

    @Test
    void shouldRegisterTheFrameworkJobsAtStartup() {
        assertThat(job(RETENTION).getSchedule()).isEqualTo("@daily");
        assertThat(job(RETENTION).getEnabled()).isTrue();
        assertThat(job(RETENTION).getNextRunAt()).isAfter(Instant.now());
        assertThat(job("backgroundJobCleanup.purgeFinishedJobs").getDescription()).contains("completed background jobs");
    }

    @Test
    void shouldKeepAnAdministratorsScheduleAcrossRestarts() {
        ScheduledJob job = job(RETENTION);
        job.setSchedule("0 0 5 * * *");
        TenantContext.runAs(TenantContext.system(null), () -> scheduledJobService.save(job));

        try {
            registrar.run(null);

            assertThat(job(RETENTION).getSchedule()).isEqualTo("0 0 5 * * *");
            assertThat(job(RETENTION).getDefaultSchedule()).isEqualTo("@daily");
        } finally {
            ScheduledJob restored = job(RETENTION);
            restored.setSchedule("@daily");
            TenantContext.runAs(TenantContext.system(null), () -> scheduledJobService.save(restored));
        }
    }

    @Test
    void shouldSwitchOffJobsWhoseCodeIsGone() {
        ScheduledJob gone = new ScheduledJob();
        gone.setJobName("removedBean.oldTask");
        gone.setBeanName("removedBean");
        gone.setMethodName("oldTask");
        gone.setSchedule("@hourly");
        gone.setDefaultSchedule("@hourly");
        gone.setEnabled(true);
        TenantContext.runAs(TenantContext.system(null), () -> scheduledJobService.save(gone));

        registrar.run(null);

        assertThat(job("removedBean.oldTask").getEnabled()).isFalse();
        assertThat(job("removedBean.oldTask").getLastStatus()).isEqualTo("Not found in code");
    }

    @Test
    void shouldQueueADueRunOnceAndReportItsOutcome() {
        jdbcTemplate.update("DELETE FROM tabBackgroundJob");
        jdbcTemplate.update("UPDATE tabScheduledJob SET next_run_at = ?, last_job = NULL, last_status = NULL WHERE name = ?",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), RETENTION);

        Instant now = Instant.now();
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(now));
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(now));

        ScheduledJob queued = job(RETENTION);
        assertThat(queued.getLastStatus()).isEqualTo(BaobabConstants.JOB_STATUS_QUEUED);
        assertThat(queued.getNextRunAt()).isAfter(now);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tabBackgroundJob WHERE job_class = ? AND method_name = ?",
                Integer.class, "exceptionLogRetention", "purgeExpiredLogs"))
                .isEqualTo(1);

        jdbcTemplate.update("UPDATE tabBackgroundJob SET status = 'Completed' WHERE name = ?", queued.getLastJob());
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(Instant.now()));
        assertThat(job(RETENTION).getLastStatus()).isEqualTo(BaobabConstants.JOB_STATUS_COMPLETED);
    }

    @Test
    void shouldPublishThisServersMetricsAsDocuments() {
        systemMetricService.publish();

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabSystemMetric WHERE metric = ?",
                Integer.class, BaobabConstants.Metrics.DOCUMENT_SAVE)).isPositive();
    }

    @Test
    void shouldKeepQueuedJobArguments() {
        jdbcTemplate.update("DELETE FROM tabBackgroundJob");
        String name = TenantContext.callAs(TenantContext.system(null),
                () -> jobManager.enqueue("exceptionLogRetention", "purgeExpiredLogs", java.util.Map.of("month", "2026-10")));

        var queued = backgroundJobService.getQueuedJobsPrivileged(10);

        assertThat(queued).singleElement().satisfies(job -> {
            assertThat(job.getName()).isEqualTo(name);
            assertThat(job.getArgumentsJson()).isEqualTo("{\"month\":\"2026-10\"}");
        });
    }

    @Test
    void shouldKeepTextFieldsSetThroughTypedSetters() {
        var entry = TenantContext.callAs(TenantContext.system(null), () -> exceptionLogger.logSync(
                com.baobab.core.service.BaobabExceptionLogger.ExceptionLogCommand.builder("Typed setter check")
                        .throwable(new IllegalStateException("boom"))
                        .build()));
        String stored = jdbcTemplate.queryForObject(
                "SELECT CAST(additional_data AS VARCHAR) FROM tabExceptionLog WHERE name = ?", String.class, entry.getName());
        assertThat(stored).contains("java.lang.IllegalStateException");

        var script = new com.baobab.core.document.ClientScript();
        script.setDocumentType("Task");
        script.setScript("frm.on('refresh', () => {});");
        var saved = TenantContext.callAs(TenantContext.system(null), () -> clientScriptService.save(script));
        var reloaded = TenantContext.callAs(TenantContext.system(null),
                () -> clientScriptService.getDocument(BaobabConstants.Resources.CLIENT_SCRIPT, saved.getName()).orElseThrow());
        assertThat(reloaded.getScript()).isEqualTo("frm.on('refresh', () => {});");
    }
}

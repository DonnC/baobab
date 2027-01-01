package com.baobab.server.config;

import com.baobab.core.document.ClientScript;
import com.baobab.core.document.ScheduledJob;
import com.baobab.core.job.BackgroundJobService;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.ScheduledJobRunner;
import com.baobab.core.job.ScheduledJobService;
import com.baobab.core.metrics.SystemMetricService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.BaobabExceptionLogger;
import com.baobab.core.service.ClientScriptService;
import com.baobab.core.utils.BaobabConstants;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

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

    @MockitoSpyBean
    private JobManager jobManager;

    @Autowired
    private BackgroundJobService backgroundJobService;

    @Autowired
    private BaobabExceptionLogger exceptionLogger;

    @Autowired
    private ClientScriptService clientScriptService;

    @Autowired
    private BaobabDB db;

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
        jdbcTemplate.update("DELETE FROM " + db.table("BackgroundJob"));
        jdbcTemplate.update("UPDATE " + db.table("ScheduledJob") + " SET next_run_at = ?, last_job = NULL, last_status = NULL WHERE name = ?",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), RETENTION);

        Instant now = Instant.now();
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(now));
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(now));

        ScheduledJob queued = job(RETENTION);
        assertThat(queued.getLastStatus()).isEqualTo(BaobabConstants.JOB_STATUS_QUEUED);
        assertThat(queued.getNextRunAt()).isAfter(now);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + db.table("BackgroundJob") + " WHERE job_class = ? AND method_name = ?",
                Integer.class, "exceptionLogRetention", "purgeExpiredLogs"))
                .isEqualTo(1);

        jdbcTemplate.update("UPDATE " + db.table("BackgroundJob") + " SET status = 'Completed' WHERE name = ?", queued.getLastJob());
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(Instant.now()));
        assertThat(job(RETENTION).getLastStatus()).isEqualTo(BaobabConstants.JOB_STATUS_COMPLETED);
    }

    @Test
    void aRunThatCannotBeQueuedStaysDueAndDoesNotHoldUpOthers() {
        String cleanup = "backgroundJobCleanup.purgeFinishedJobs";
        jdbcTemplate.update("DELETE FROM " + db.table("BackgroundJob"));
        jdbcTemplate.update("UPDATE " + db.table("ScheduledJob") + " SET next_run_at = ?, last_job = NULL, last_status = NULL WHERE name IN (?, ?)",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), RETENTION, cleanup);
        AtomicBoolean broken = new AtomicBoolean(true);
        Mockito.doAnswer(call -> {
            Object name = call.callRealMethod();
            // The job row was written before the failure, as when the database drops out at the end.
            if (broken.get() && "exceptionLogRetention".equals(call.getArgument(0))) throw new IllegalStateException("database went away");
            return name;
        }).when(jobManager).enqueue(ArgumentMatchers.anyString(), ArgumentMatchers.anyString(), ArgumentMatchers.anyMap());

        Instant now = Instant.now();
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(now));
        assertThat(job(RETENTION).getNextRunAt()).isBefore(now);
        assertThat(job(RETENTION).getLastJob()).isNull();
        assertThat(job(RETENTION).getLastStatus()).isEqualTo("Could not be queued");
        assertThat(queuedRuns("exceptionLogRetention")).isZero();
        assertThat(queuedRuns("backgroundJobCleanup")).isEqualTo(1);

        broken.set(false);
        TenantContext.runAs(TenantContext.system(null), () -> runner.runDue(Instant.now()));
        assertThat(queuedRuns("exceptionLogRetention")).isEqualTo(1);
        assertThat(job(RETENTION).getLastStatus()).isEqualTo(BaobabConstants.JOB_STATUS_QUEUED);
        assertThat(job(RETENTION).getLastJob()).isNotNull();
    }

    private int queuedRuns(String bean) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + db.table("BackgroundJob") + " WHERE job_class = ?", Integer.class, bean);
    }

    @Test
    void shouldPublishThisServersMetricsAsDocuments() {
        systemMetricService.publish();

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + db.table("SystemMetric") + " WHERE metric = ?",
                Integer.class, BaobabConstants.Metrics.DOCUMENT_SAVE)).isPositive();
    }

    @Test
    void shouldKeepQueuedJobArguments() {
        jdbcTemplate.update("DELETE FROM " + db.table("BackgroundJob"));
        String name = TenantContext.callAs(TenantContext.system(null),
                () -> jobManager.enqueue("exceptionLogRetention", "purgeExpiredLogs", Map.of("month", "2026-10")));

        var queued = backgroundJobService.getQueuedJobsPrivileged(10);

        assertThat(queued).singleElement().satisfies(job -> {
            assertThat(job.getName()).isEqualTo(name);
            assertThat(job.getArgumentsJson()).isEqualTo("{\"month\":\"2026-10\"}");
        });
    }

    @Test
    void shouldKeepTextFieldsSetThroughTypedSetters() {
        var entry = TenantContext.callAs(TenantContext.system(null), () -> exceptionLogger.logSync(
                BaobabExceptionLogger.ExceptionLogCommand.builder("Typed setter check")
                        .throwable(new IllegalStateException("boom"))
                        .build()));
        String stored = jdbcTemplate.queryForObject(
                "SELECT CAST(additional_data AS VARCHAR) FROM " + db.table("ExceptionLog") + " WHERE name = ?", String.class, entry.getName());
        assertThat(stored).contains("java.lang.IllegalStateException");

        var script = new ClientScript();
        script.setDocumentType("Task");
        script.setScript("frm.on('refresh', () => {});");
        var saved = TenantContext.callAs(TenantContext.system(null), () -> clientScriptService.save(script));
        var reloaded = TenantContext.callAs(TenantContext.system(null),
                () -> clientScriptService.getDocument(BaobabConstants.Resources.CLIENT_SCRIPT, saved.getName()).orElseThrow());
        assertThat(reloaded.getScript()).isEqualTo("frm.on('refresh', () => {});");
    }
}

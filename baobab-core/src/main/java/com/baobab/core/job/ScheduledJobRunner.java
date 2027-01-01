package com.baobab.core.job;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabTimeUtils;
import com.baobab.core.utils.BaobabUpgradeMaintenance;
import java.util.ArrayList;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Queues each enabled ScheduledJob as a BackgroundJob when it is due, so every run appears in Desk
 * with its outcome. A due run is claimed with a conditional update of its next run time, so
 * instances sharing a database queue it once. The claim and the job are committed together: a run that cannot be
 * queued stays due.
 */
@Component
@Slf4j
public class ScheduledJobRunner {

    private static final Set<String> UNFINISHED = Set.of(
            BaobabConstants.JOB_STATUS_QUEUED, BaobabConstants.JOB_STATUS_RUNNING);

    private static final String NOT_QUEUED = "Could not be queued";

    private final BaobabDB baobabDB;
    private final BResourceRegistry resourceRegistry;
    private final JobManager jobManager;
    private final TransactionTemplate transactions;
    @Value("${baobab.bootstrap.workspaceRoot:}")
    private String workspaceRoot = "";
    @Value("${baobab.scheduling.enabled:true}")
    private boolean schedulingEnabled = true;

    public ScheduledJobRunner(BaobabDB baobabDB, BResourceRegistry resourceRegistry, JobManager jobManager,
            PlatformTransactionManager transactionManager) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.jobManager = jobManager;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Scheduled(
            fixedDelayString = "${baobab.scheduler.tick-interval:30000}",
            initialDelayString = "${baobab.scheduler.tick-interval:30000}")
    public void tick() {
        if (!schedulingEnabled || BaobabUpgradeMaintenance.isActive(Path.of(workspaceRoot))) {
            return;
        }
        try {
            TenantContext.runAs(TenantContext.system(null), () -> runDue(Instant.now()));
        } catch (Exception exception) {
            log.warn("Scheduled job tick skipped: {}", exception.getMessage());
        }
    }

    /** Returns how many runs were queued. */
    public int runDue(Instant now) {
        BResourceDefinition definition = resourceRegistry.getRequired(BaobabConstants.Resources.SCHEDULED_JOB);
        int queued = 0;
        // Every enabled job, a page at a time: none is left out however many there are.
        List<Map<String, Object>> rows = new ArrayList<>();
        baobabDB.eachRawPage(definition, List.of(new FilterCriterion("enabled", SqlFilterOperator.EQ, true)), RawSqlMode.PRIVILEGED, BaobabPages.defaultSize(), rows::addAll);
        for (Map<String, Object> row : rows) {
            String name = (String) row.get(BaobabConstants.FIELD_NAME);
            try {
                refreshLastStatus(definition, name, row);
                if (Boolean.TRUE.equals(transactions.execute(status -> queueIfDue(definition, name, row, now)))) {
                    queued++;
                }
            } catch (RuntimeException failure) {
                // Rolled back, so the run is still due and the next tick tries again; the other schedules go on.
                log.warn("Scheduled job {} could not be queued and stays due: {}", name, failure.getMessage(), failure);
                showNotQueued(definition, name, row);
            }
        }
        return queued;
    }

    /** Moves the schedule on, creates the job and links it. The caller's transaction keeps all three or none. */
    private boolean queueIfDue(BResourceDefinition definition, String name, Map<String, Object> row, Instant now) {
        Object storedNext = row.get("next_run_at");
        Instant next = BaobabTimeUtils.toInstant(storedNext);
        Instant scheduledNext = ScheduledJobService.nextRun((String) row.get("schedule"), now);
        if (next == null || next.isAfter(scheduledNext)) {
            // Missing, or the schedule was shortened: move the next run to where the schedule puts it.
            baobabDB.updateIf(definition, name, expected(storedNext), Map.of("next_run_at", scheduledNext));
            return false;
        }
        if (next.isAfter(now)) {
            return false;
        }
        if (jobManager.turnedOff((String) row.get("bean_name"))) {
            // Its app is turned off: the schedule moves on without a job, so nothing piles up to run when it is back.
            baobabDB.updateIf(definition, name, expected(storedNext), Map.of("next_run_at", scheduledNext));
            return false;
        }
        boolean claimed = baobabDB.updateIf(definition, name, expected(storedNext), Map.of(
                "next_run_at", scheduledNext,
                "last_run_at", now,
                "last_status", BaobabConstants.JOB_STATUS_QUEUED));
        if (claimed) {
            String jobName = jobManager.enqueue(
                    (String) row.get("bean_name"), (String) row.get("method_name"),
                    // The slot this run is for: a job that must act once per slot keys its work by it.
                    Map.of("scheduled_job", name, "scheduled_at", next.toString()));
            baobabDB.updateIf(definition, name, Map.of(), Map.of("last_job", jobName));
        }
        return claimed;
    }

    private void showNotQueued(BResourceDefinition definition, String name, Map<String, Object> row) {
        if (NOT_QUEUED.equals(row.get("last_status"))) {
            return;
        }
        try {
            // Only while the run is still due, so another server that queued it meanwhile keeps its status.
            baobabDB.updateIf(definition, name, expected(row.get("next_run_at")), Map.of("last_status", NOT_QUEUED));
        } catch (RuntimeException unavailable) {
            log.debug("Could not record the status of scheduled job {}", name, unavailable);
        }
    }

    private void refreshLastStatus(BResourceDefinition definition, String name, Map<String, Object> row) {
        Object lastJob = row.get("last_job");
        if (lastJob == null || !UNFINISHED.contains(row.get("last_status"))) {
            return;
        }
        BResourceDefinition jobs = resourceRegistry.getRequired(BaobabConstants.Resources.BACKGROUND_JOB);
        baobabDB.getRawList(jobs, List.of(new FilterCriterion(BaobabConstants.FIELD_NAME, SqlFilterOperator.EQ, lastJob)),
                        1, 0, RawSqlMode.PRIVILEGED)
                .stream()
                .map(job -> job.get(BaobabConstants.JobFields.STATUS))
                .filter(status -> status != null && !status.equals(row.get("last_status")))
                .findFirst()
                .ifPresent(status -> baobabDB.updateIf(definition, name, Map.of(), Map.of("last_status", status)));
    }

    private static Map<String, Object> expected(Object storedNext) {
        Map<String, Object> expected = new HashMap<>();
        // Compare as an Instant: drivers return zone-less timestamps that would not match exactly.
        expected.put("next_run_at", BaobabTimeUtils.toInstant(storedNext));
        return expected;
    }
}

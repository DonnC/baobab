package com.baobab.core.job;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component("backgroundJobCleanup")
@Slf4j
public class BackgroundJobCleanup {

    private final ExpiredDocumentPurger purger;
    private final int completedRetentionDays;
    private final int failedRetentionDays;
    private final ObjectProvider<BaobabSettingsProvider> settings;
    private final ObjectProvider<BackgroundJobQueue> queue;

    public BackgroundJobCleanup(
            ExpiredDocumentPurger purger,
            ObjectProvider<BackgroundJobQueue> queue,
            @Value("${baobab.jobs.completed-retention-days:7}") int completedRetentionDays,
            @Value("${baobab.jobs.failed-retention-days:30}") int failedRetentionDays,
            ObjectProvider<BaobabSettingsProvider> settings) {
        this.purger = purger;
        this.queue = queue;
        this.settings = settings;
        this.completedRetentionDays = completedRetentionDays;
        this.failedRetentionDays = failedRetentionDays;
    }

    @BaobabJob(schedule = "0 30 2 * * *",
            description = "Deletes completed background jobs after the days in System Settings → Housekeeping "
                    + "(default 7, baobab.jobs.completed-retention-days) and failed ones after theirs (default 30).")
    public void purgeFinishedJobs() {
        var chosen = settings.getIfAvailable();
        var housekeeping = chosen == null ? null : chosen.of(BaobabConstants.DEFAULT_TENANT).housekeeping();
        int purged = purge(BaobabConstants.JOB_STATUS_COMPLETED, housekeeping == null ? completedRetentionDays : housekeeping.finishedJobDays())
                + purge(BaobabConstants.JOB_STATUS_FAILED, housekeeping == null ? failedRetentionDays : housekeeping.failedJobDays());
        if (purged > 0) {
            log.info("Purged {} finished background job(s)", purged);
        }
    }

    @BaobabJob(schedule = "0 */10 * * * *",
            description = "Forgets job lanes with nothing queued or running, such as the lane of each finished bot run.")
    public void forgetIdleLanes() {
        BackgroundJobQueue jobs = queue.getIfAvailable();
        if (jobs != null) jobs.forgetIdleLanes();
    }

    private int purge(String status, int retentionDays) {
        return purger.purge(BaobabConstants.Resources.BACKGROUND_JOB, List.of(
                new FilterCriterion(BaobabConstants.JobFields.STATUS, SqlFilterOperator.EQ, status),
                new FilterCriterion(BaobabConstants.FIELD_MODIFIED_AT, SqlFilterOperator.LT,
                        LocalDateTime.now().minusDays(Math.max(1, retentionDays)))));
    }
}

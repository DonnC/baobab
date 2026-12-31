package com.baobab.core.job;

import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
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
    private final org.springframework.beans.factory.ObjectProvider<com.baobab.core.settings.BaobabSettingsProvider> settings;

    public BackgroundJobCleanup(
            ExpiredDocumentPurger purger,
            @Value("${baobab.jobs.completed-retention-days:7}") int completedRetentionDays,
            @Value("${baobab.jobs.failed-retention-days:30}") int failedRetentionDays,
            org.springframework.beans.factory.ObjectProvider<com.baobab.core.settings.BaobabSettingsProvider> settings) {
        this.purger = purger;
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

    private int purge(String status, int retentionDays) {
        return purger.purge(BaobabConstants.Resources.BACKGROUND_JOB, List.of(
                new FilterCriterion(BaobabConstants.JobFields.STATUS, SqlFilterOperator.EQ, status),
                new FilterCriterion(BaobabConstants.FIELD_MODIFIED_AT, SqlFilterOperator.LT,
                        LocalDateTime.now().minusDays(Math.max(1, retentionDays)))));
    }
}

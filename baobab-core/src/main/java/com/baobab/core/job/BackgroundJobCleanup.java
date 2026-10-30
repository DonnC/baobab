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

    public BackgroundJobCleanup(
            ExpiredDocumentPurger purger,
            @Value("${baobab.jobs.completed-retention-days:7}") int completedRetentionDays,
            @Value("${baobab.jobs.failed-retention-days:30}") int failedRetentionDays) {
        this.purger = purger;
        this.completedRetentionDays = completedRetentionDays;
        this.failedRetentionDays = failedRetentionDays;
    }

    @BaobabJob(schedule = "0 30 2 * * *",
            description = "Deletes completed background jobs after baobab.jobs.completed-retention-days (default 7) "
                    + "and failed ones after baobab.jobs.failed-retention-days (default 30).")
    public void purgeFinishedJobs() {
        int purged = purge(BaobabConstants.JOB_STATUS_COMPLETED, completedRetentionDays)
                + purge(BaobabConstants.JOB_STATUS_FAILED, failedRetentionDays);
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

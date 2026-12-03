package com.baobab.server.config;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component("exceptionLogRetention")
@Slf4j
public class ExceptionLogRetentionWorker {

    private final ExpiredDocumentPurger purger;
    private final BaobabExceptionLogProperties properties;

    public ExceptionLogRetentionWorker(ExpiredDocumentPurger purger, BaobabExceptionLogProperties properties) {
        this.purger = purger;
        this.properties = properties;
    }

    @BaobabJob(schedule = "@daily",
            description = "Deletes exception log entries older than baobab.exceptions.retention-days (default 14).")
    public void purgeExpiredLogs() {
        int purged = purgeOlderThan(LocalDateTime.now().minusDays(Math.max(1, properties.getRetentionDays())));
        if (purged > 0) {
            log.info("Purged {} expired exception log record(s) older than {} day(s)", purged, properties.getRetentionDays());
        }
    }

    /** An entry still recurring is kept: age counts from when it was last seen, or created for older entries. */
    int purgeOlderThan(LocalDateTime cutoff) {
        java.time.Instant lastSeenCutoff = cutoff.atZone(java.time.ZoneId.systemDefault()).toInstant();
        return purger.purge(BaobabConstants.Resources.EXCEPTION_LOG,
                List.of(new FilterCriterion("last_seen", SqlFilterOperator.LT, lastSeenCutoff)))
                + purger.purge(BaobabConstants.Resources.EXCEPTION_LOG, List.of(
                        new FilterCriterion("last_seen", SqlFilterOperator.EQ, null),
                        new FilterCriterion(BaobabConstants.FIELD_CREATED_AT, SqlFilterOperator.LT, cutoff)));
    }
}

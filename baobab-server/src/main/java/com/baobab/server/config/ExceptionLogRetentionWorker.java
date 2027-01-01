package com.baobab.server.config;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.utils.BaobabConstants;
import java.time.Instant;
import java.time.ZoneId;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component("exceptionLogRetention")
@Slf4j
public class ExceptionLogRetentionWorker {

    private final ExpiredDocumentPurger purger;
    private final BaobabExceptionLogProperties properties;

    private final ObjectProvider<BaobabSettingsProvider> settings;

    public ExceptionLogRetentionWorker(ExpiredDocumentPurger purger, BaobabExceptionLogProperties properties,
                                       ObjectProvider<BaobabSettingsProvider> settings) {
        this.purger = purger;
        this.properties = properties;
        this.settings = settings;
    }

    @BaobabJob(schedule = "@daily",
            description = "Deletes exception log entries older than System Settings → Housekeeping says (default 14 days, baobab.exceptions.retention-days).")
    public void purgeExpiredLogs() {
        var chosen = settings.getIfAvailable();
        int days = Math.max(1, chosen == null ? properties.getRetentionDays()
                : chosen.of(BaobabConstants.DEFAULT_TENANT).housekeeping().exceptionLogDays());
        int purged = purgeOlderThan(LocalDateTime.now().minusDays(days));
        if (purged > 0) {
            log.info("Purged {} expired exception log record(s) older than {} day(s)", purged, days);
        }
    }

    /** An entry still recurring is kept: age counts from when it was last seen, or created for older entries. */
    int purgeOlderThan(LocalDateTime cutoff) {
        Instant lastSeenCutoff = cutoff.atZone(ZoneId.systemDefault()).toInstant();
        return purger.purge(BaobabConstants.Resources.EXCEPTION_LOG,
                List.of(new FilterCriterion("last_seen", SqlFilterOperator.LT, lastSeenCutoff)))
                + purger.purge(BaobabConstants.Resources.EXCEPTION_LOG, List.of(
                        new FilterCriterion("last_seen", SqlFilterOperator.EQ, null),
                        new FilterCriterion(BaobabConstants.FIELD_CREATED_AT, SqlFilterOperator.LT, cutoff)));
    }
}

package com.baobab.server.report;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.utils.BaobabConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Deletes report and list export files once they are {@code baobab.reports.keep-files-days} old (default 30), with
 * their stored content, so exports don't pile up for ever. Set it to 0 to keep them.
 */
@Component("baobabReportFileRetention")
public class ReportFileRetention {
    private static final Logger LOG = LoggerFactory.getLogger(ReportFileRetention.class);

    private final ExpiredDocumentPurger purger;
    private final int keepDays;

    public ReportFileRetention(ExpiredDocumentPurger purger, @Value("${baobab.reports.keep-files-days:30}") int keepDays) {
        this.purger = purger;
        this.keepDays = keepDays;
    }

    @BaobabJob(schedule = "0 30 3 * * *", description = "Deletes export files older than baobab.reports.keep-files-days (default 30).")
    public void purgeOldExports() {
        if (keepDays <= 0) return;
        int purged = purgeOlderThan(LocalDateTime.now().minusDays(keepDays));
        if (purged > 0) LOG.info("Deleted {} export file(s) older than {} day(s)", purged, keepDays);
    }

    int purgeOlderThan(LocalDateTime cutoff) {
        return purger.purge(BaobabConstants.Resources.FILE, List.of(
                new FilterCriterion(BaobabConstants.FileFields.FOLDER_PATH, SqlFilterOperator.EQ, ReportExports.EXPORT_FOLDER),
                new FilterCriterion(BaobabConstants.FIELD_CREATED_AT, SqlFilterOperator.LT, cutoff)));
    }
}

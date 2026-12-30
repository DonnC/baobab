package com.baobab.server.notification;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Deletes notifications people have read, once they are older than System Settings → Housekeeping says (90 days by
 * default, {@code baobab.notifications.read-retention-days}). Unread ones stay until they are read.
 */
@Slf4j
@Component
class ReadNotificationCleanup {
    private final ExpiredDocumentPurger purger;
    private final BaobabSettingsProvider settings;

    ReadNotificationCleanup(ExpiredDocumentPurger purger, BaobabSettingsProvider settings) {
        this.purger = purger;
        this.settings = settings;
    }

    @BaobabJob(schedule = "0 45 2 * * *", description = "Deletes read notifications older than System Settings → Housekeeping says (default 90 days).")
    public void purgeRead() {
        int days = settings.of(BaobabConstants.DEFAULT_TENANT).housekeeping().readNotificationDays();
        int purged = purgeReadBefore(LocalDateTime.now().minusDays(Math.max(1, days)));
        if (purged > 0) log.info("Deleted {} read notification(s) older than {} day(s)", purged, days);
    }

    int purgeReadBefore(LocalDateTime cutoff) {
        return purger.purge(BaobabConstants.Resources.USER_NOTIFICATION, List.of(
                new FilterCriterion("read", SqlFilterOperator.EQ, true),
                new FilterCriterion("read_at", SqlFilterOperator.LT, cutoff)));
    }
}

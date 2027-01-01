package com.baobab.server.notification;

import com.baobab.core.job.BaobabJob;
import com.baobab.core.notification.NotificationBuilder;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.ExpiredDocumentPurger;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.utils.BaobabConstants;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Deletes notifications people have read, once they are older than System Settings → Housekeeping says (90 days by
 * default, {@code baobab.notifications.read-retention-days}). Unread ones stay until they are read. Banners are
 * deleted, read or not, once they have stopped showing for as long ({@code banner-retention-days}, 14): they were for
 * that time only, and the Announcement record keeps what was sent.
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

    @BaobabJob(schedule = "0 45 2 * * *", description = "Deletes read notifications and ended banners older than System Settings → Housekeeping says (default 90 and 14 days).")
    public void purgeRead() {
        int days = settings.of(BaobabConstants.DEFAULT_TENANT).housekeeping().readNotificationDays();
        int purged = purgeReadBefore(LocalDateTime.now().minusDays(Math.max(1, days)));
        if (purged > 0) log.info("Deleted {} read notification(s) older than {} day(s)", purged, days);
        int bannerDays = settings.of(BaobabConstants.DEFAULT_TENANT).housekeeping().endedBannerDays();
        int banners = purgeBannersEndedBefore(Instant.now().minus(Duration.ofDays(Math.max(1, bannerDays))));
        if (banners > 0) log.info("Deleted {} banner notification(s) that ended over {} day(s) ago", banners, bannerDays);
    }

    int purgeBannersEndedBefore(Instant cutoff) {
        return purger.purge(BaobabConstants.Resources.USER_NOTIFICATION, List.of(
                new FilterCriterion("display", SqlFilterOperator.EQ, NotificationBuilder.BANNER),
                new FilterCriterion("show_until", SqlFilterOperator.LT, cutoff)));
    }

    int purgeReadBefore(LocalDateTime cutoff) {
        return purger.purge(BaobabConstants.Resources.USER_NOTIFICATION, List.of(
                new FilterCriterion("read", SqlFilterOperator.EQ, true),
                new FilterCriterion("read_at", SqlFilterOperator.LT, cutoff)));
    }
}

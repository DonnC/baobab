package com.baobab.server.notification;

import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.persistence.BaobabDB;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The notification tables and indexes the document definitions cannot describe, made once at start, not by the first
 * request that needs them:
 * <ul>
 *   <li>the staging table for a large notification's named people, so twelve first sends at once never race to create it;</li>
 *   <li>{@code idx_delivery_open}, the waiting deliveries the sweep reads, and {@code idx_delivery_lane}, the waiting
 *       deliveries of one paced channel, both partial (PostgreSQL) and built without blocking writes, on their own
 *       thread so a long transaction delays the index, never the sweep;</li>
 *   <li>{@code idx_inbox_once}, one inbox item per notification and person, so a send repeated after a crash never
 *       shows twice.</li>
 * </ul>
 * Also removes a notification's staged addresses when the notification is deleted.
 */
@Slf4j
@Component
public class NotificationTables {
    private final JdbcTemplate jdbc;
    private final BaobabDB db;
    private final NotificationRecipients recipients;

    public NotificationTables(JdbcTemplate jdbc, BaobabDB db, NotificationRecipients recipients) {
        this.jdbc = jdbc;
        this.db = db;
        this.recipients = recipients;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void atStart() {
        try {
            recipients.ensureStagingTable();
        } catch (RuntimeException notYet) {
            log.warn("The notification staging table could not be made at start; the first large send makes it: {}", notYet.getMessage());
        }
        Thread builder = new Thread(this::buildIndexes, "BaobabNotifyIndexes");
        builder.setDaemon(true);
        builder.start();
    }

    private void buildIndexes() {
        String deliveries = db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY);
        String waiting = " WHERE status IN ('" + NotificationStatus.QUEUED + "','" + NotificationStatus.RETRYING + "','" + NotificationStatus.SENDING + "')";
        BaobabMigrationService migrations = new BaobabMigrationService(jdbc.getDataSource());
        build(migrations, "idx_delivery_open", "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_delivery_open ON " + deliveries
                + " (next_attempt_at, name)" + waiting);
        build(migrations, "idx_delivery_lane", "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_delivery_lane ON " + deliveries
                + " (tenant_id, channel, next_attempt_at, name)" + waiting);
        String inbox = db.table(BaobabConstants.Resources.USER_NOTIFICATION);
        // A person's banners still to close: Desk asks for the newest three and how many there are on each page load.
        build(migrations, "idx_inbox_banner", "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_inbox_banner ON "
                + inbox + " (tenant_id, owner, show_until) WHERE display = 'banner' AND read = false AND dismissed = false");
        // A person's pop-ups still to deal with, asked for each time Desk opens.
        build(migrations, "idx_inbox_dialog", "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_inbox_dialog ON "
                + inbox + " (tenant_id, owner, created_at) WHERE display = 'dialog' AND acknowledged_at IS NULL AND dismissed = false");
        // A database from before the index may hold the same notice twice for a person; one copy is kept.
        build(migrations, "idx_inbox_once", "CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS idx_inbox_once ON "
                + inbox + " (tenant_id, notification, owner) WHERE notification IS NOT NULL",
                "DELETE FROM " + inbox + " a USING " + inbox + " b WHERE a.notification IS NOT NULL AND a.tenant_id = b.tenant_id"
                        + " AND a.notification = b.notification AND a.owner = b.owner AND a.id > b.id");
    }

    private static void build(BaobabMigrationService migrations, String name, String sql) {
        build(migrations, name, sql, null);
    }

    private static void build(BaobabMigrationService migrations, String name, String sql, String prepareSql) {
        try {
            if (!migrations.ensureIndex(name, sql, prepareSql)) log.warn("The index {} is not built yet; it is tried again at the next start", name);
        } catch (RuntimeException failed) {
            log.warn("The index {} could not be built: {}", name, failed.getMessage());
        }
    }

    @BaobabHook(resource = BaobabConstants.Resources.NOTIFICATION, event = HookEvent.AFTER_DELETE)
    public void notificationDeleted(HookContext context) {
        var notification = context.document() != null ? context.document() : context.oldDocument();
        if (notification == null || notification.getName() == null) return;
        try {
            recipients.unstage(notification.getName());
        } catch (RuntimeException notThere) {
            log.debug("No staged addresses removed for {}: {}", notification.getName(), notThere.getMessage());
        }
    }
}

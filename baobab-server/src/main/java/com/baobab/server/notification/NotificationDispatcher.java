package com.baobab.server.notification;

import com.baobab.core.document.Notification;
import com.baobab.core.document.NotificationChannel;
import com.baobab.core.document.NotificationDelivery;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.BaobabNotificationChannel;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.ChannelSettings;
import com.baobab.core.notification.DeliveryResult;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sends deliveries on the notification workers. A delivery is claimed with a conditional update (status and attempt
 * count), so two servers never send it twice at once; a claim is a two-minute lease, and a server that stops
 * mid-send leaves it for the sweeper. Failures are retried after 1, 5, 30, 120 and 360 minutes, then marked Failed.
 */
@Slf4j
@Component
public class NotificationDispatcher {
    static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration[] BACKOFF = {Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
            Duration.ofHours(2), Duration.ofHours(6)};

    private final NotificationDeliveryService deliveries;
    private final NotificationDocumentService notifications;
    private final NotificationChannelService channelRecords;
    private final NotificationChannels channels;
    private final NotificationRecipients recipients;
    private final BaobabDB db;
    private final BResourceRegistry registry;
    private final JdbcTemplate jdbc;
    private final ThreadPoolTaskExecutor executor;
    private final BaobabNotificationProperties properties;
    private final EmailLayoutService emailLayout;

    public NotificationDispatcher(NotificationDeliveryService deliveries, NotificationDocumentService notifications,
                                  NotificationChannelService channelRecords, NotificationChannels channels,
                                  NotificationRecipients recipients, BaobabDB db, BResourceRegistry registry, JdbcTemplate jdbc,
                                  @Qualifier("baobabNotificationExecutor") ThreadPoolTaskExecutor executor,
                                  BaobabNotificationProperties properties, EmailLayoutService emailLayout) {
        this.deliveries = deliveries;
        this.notifications = notifications;
        this.channelRecords = channelRecords;
        this.channels = channels;
        this.recipients = recipients;
        this.db = db;
        this.registry = registry;
        this.jdbc = jdbc;
        this.executor = executor;
        this.properties = properties;
        this.emailLayout = emailLayout;
    }

    /** Hands deliveries to the workers; any the queue cannot take wait in the database for the sweeper. */
    public void submit(String tenant, List<String> names) {
        for (String name : names) {
            try {
                executor.execute(() -> TenantContext.runAs(TenantContext.system(tenant), () -> dispatchQuietly(name)));
            } catch (TaskRejectedException full) {
                log.debug("Notification queue full; delivery {} waits for the sweeper", name);
                return;
            }
        }
    }

    /** Picks up due retries, deliveries the queue could not take, and sends interrupted by a stopped server. */
    @Scheduled(fixedDelayString = "${baobab.notifications.sweep-interval-ms:15000}", initialDelayString = "${baobab.notifications.sweep-interval-ms:15000}")
    public void sweep() {
        Instant now = Instant.now();
        List<Map<String, Object>> due;
        try {
            due = jdbc.queryForList("SELECT name, tenant_id FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY) + " WHERE (status IN (?, ?) AND next_attempt_at <= ?)"
                            + " OR (status = ? AND lease_until < ?) ORDER BY next_attempt_at FETCH FIRST 200 ROWS ONLY",
                    NotificationStatus.QUEUED, NotificationStatus.RETRYING, java.sql.Timestamp.from(now),
                    NotificationStatus.SENDING, java.sql.Timestamp.from(now));
        } catch (org.springframework.dao.DataAccessException notReady) {
            return;   // the table is created by schema sync; nothing to send before that
        }
        for (Map<String, Object> row : due) {
            String tenant = String.valueOf(row.get("tenant_id"));
            submit(tenant, List.of(String.valueOf(row.get("name"))));
        }
    }

    private void dispatchQuietly(String name) {
        try {
            dispatch(name);
        } catch (RuntimeException unexpected) {
            log.warn("Notification delivery {} could not be processed: {}", name, unexpected.getMessage(), unexpected);
        }
    }

    /** Sends one delivery now, in the current workspace, if it is due and no one else holds it. */
    public void dispatch(String name) {
        NotificationDelivery delivery = deliveries.getDocument(BaobabConstants.Resources.NOTIFICATION_DELIVERY, name).orElse(null);
        if (delivery == null) return;
        Instant now = Instant.now();
        boolean waiting = NotificationStatus.QUEUED.equals(delivery.getStatus()) || NotificationStatus.RETRYING.equals(delivery.getStatus());
        boolean abandoned = NotificationStatus.SENDING.equals(delivery.getStatus())
                && (delivery.getLeaseUntil() == null || delivery.getLeaseUntil().isBefore(now));
        if (!(waiting && (delivery.getNextAttemptAt() == null || !delivery.getNextAttemptAt().isAfter(now))) && !abandoned) return;
        int attempt = (delivery.getAttempts() == null ? 0 : delivery.getAttempts()) + 1;
        Map<String, Object> expected = new HashMap<>();
        expected.put("status", delivery.getStatus());
        expected.put("attempts", delivery.getAttempts() == null ? 0 : delivery.getAttempts());
        Map<String, Object> claim = new HashMap<>();
        claim.put("status", NotificationStatus.SENDING);
        claim.put("attempts", attempt);
        claim.put("lease_until", now.plus(LEASE));
        if (!db.updateIf(definition(), name, expected, claim)) return;

        Notification notification = notifications.findById(delivery.getNotification()).orElse(null);
        String error = null;
        boolean retry = false;
        DeliveryResult result = null;
        try {
            if (notification == null) throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "Its notification is gone.");
            BaobabNotificationChannel channel;
            ChannelSettings settings;
            if (delivery.getChannel() == null) {
                channel = channels.require(delivery.getChannelType(), null);
                settings = new ChannelSettings(delivery.getChannelType(), Map.of(), null);
            } else {
                NotificationChannel account = channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, delivery.getChannel())
                        .filter(found -> Boolean.TRUE.equals(found.getEnabled()))
                        .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.NO_CHANNEL,
                                "Notification Channel " + delivery.getChannel() + " is missing or disabled."));
                channel = channels.require(account.getChannelType(), account.getProvider());
                settings = channelRecords.settings(account);
            }
            ChannelMessage message = message(delivery, notification);
            if (channel.html()) message = withBody(message, emailLayout.wrap(message));
            result = channel.send(message, settings);
        } catch (BaobabNotificationException refused) {
            error = refused.getMessage();
            retry = refused.isRetryable();
        } catch (Exception failed) {
            error = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
            retry = true;
        }

        NotificationDelivery current = deliveries.getDocument(BaobabConstants.Resources.NOTIFICATION_DELIVERY, name).orElse(delivery);
        current.setLeaseUntil(null);
        if (error == null) {
            current.setStatus(NotificationStatus.SENT);
            current.setSentAt(Instant.now());
            current.setProviderMessageId(result == null ? null : truncate(result.providerMessageId(), 240));
            current.setLastError(null);
        } else if (retry && attempt < properties.getMaxAttempts()) {
            current.setStatus(NotificationStatus.RETRYING);
            current.setNextAttemptAt(Instant.now().plus(BACKOFF[Math.min(attempt - 1, BACKOFF.length - 1)]));
            current.setLastError(truncate(error, 2000));
        } else {
            current.setStatus(NotificationStatus.FAILED);
            current.setLastError(truncate(error, 2000));
        }
        deliveries.save(current);
        if (error != null) log.info("Notification delivery {} ({}) failed, attempt {}: {}", name, delivery.getChannelType(), attempt, error);
        if (notification != null) rollUp(notification);
    }

    /** Queues a Failed delivery again, now. */
    public boolean retry(String name) {
        NotificationDelivery delivery = deliveries.getDocument(BaobabConstants.Resources.NOTIFICATION_DELIVERY, name)
                .orElseThrow(() -> new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "No delivery " + name + "."));
        if (!NotificationStatus.FAILED.equals(delivery.getStatus()) && !NotificationStatus.RETRYING.equals(delivery.getStatus()))
            throw new BaobabNotificationException(BaobabNotificationException.Reason.INVALID_REQUEST, "Only failed or retrying deliveries can be retried.");
        delivery.setStatus(NotificationStatus.RETRYING);
        delivery.setAttempts(0);
        delivery.setNextAttemptAt(Instant.now());
        deliveries.save(delivery);
        submit(TenantContext.requireTenantId(), List.of(name));
        return true;
    }

    private ChannelMessage message(NotificationDelivery delivery, Notification notification) {
        ResolvedRecipient person = delivery.getRecipient() == null ? new ResolvedRecipient(null, null, null, null)
                : recipients.user(delivery.getRecipient()).orElseGet(() -> delivery.getRecipient().contains("@")
                        ? ResolvedRecipient.ofEmail(delivery.getRecipient()) : ResolvedRecipient.ofPhone(delivery.getRecipient()));
        Map<String, Object> data = notification.getDataJson() == null ? Map.of() : BaobabJsonUtils.toMap(notification.getDataJson());
        return new ChannelMessage(delivery.getName(), notification.getName(), TenantContext.requireTenantId(), notification.getEvent(),
                person, delivery.getAddress(), delivery.getSubject(), delivery.getBody(), delivery.getTextBody(),
                notification.getActionUrl(), notification.getReferenceType(), notification.getReferenceName(),
                notification.getPriority(), data);
    }

    /** The same message with its HTML body in the workspace's email layout. */
    private static ChannelMessage withBody(ChannelMessage m, String body) {
        return new ChannelMessage(m.deliveryId(), m.notification(), m.tenant(), m.event(), m.recipient(), m.address(),
                m.subject(), body, m.text(), m.actionUrl(), m.referenceType(), m.referenceName(), m.priority(), m.data());
    }

    /** The notification is Sent when every delivery is, Failed when none is, Partly sent otherwise. */
    private void rollUp(Notification notification) {
        List<NotificationDelivery> all = deliveries.getList(BaobabConstants.Resources.NOTIFICATION_DELIVERY,
                List.of(new FilterCriterion("notification", SqlFilterOperator.EQ, notification.getId())), 1000, 0);
        int sent = 0;
        int failed = 0;
        for (NotificationDelivery delivery : all) {
            String status = delivery.getStatus();
            if (NotificationStatus.QUEUED.equals(status) || NotificationStatus.SENDING.equals(status) || NotificationStatus.RETRYING.equals(status)) return;
            if (NotificationStatus.SENT.equals(status)) sent++;
            else failed++;
        }
        String status = failed == 0 ? NotificationStatus.SENT : sent == 0 ? NotificationStatus.FAILED : NotificationStatus.PARTLY_SENT;
        // Compared with the stored status, so a later retry can turn Failed into Sent and two workers never both write.
        notifications.findById(notification.getId()).map(Notification::getStatus)
                .filter(current -> !status.equals(current))
                .ifPresent(current -> db.updateIf(registry.getRequired(BaobabConstants.Resources.NOTIFICATION),
                        notification.getName(), Map.of("status", current), Map.of("status", status)));
    }

    private BResourceDefinition definition() {
        return registry.getRequired(BaobabConstants.Resources.NOTIFICATION_DELIVERY);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}

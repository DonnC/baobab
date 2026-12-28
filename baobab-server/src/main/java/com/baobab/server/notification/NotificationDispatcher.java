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
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Sends deliveries on the notification workers. A delivery is claimed with a conditional update (status and attempt
 * count), so two servers never send it twice at once; a claim is a two-minute lease, renewed
 * while the send runs, and a server that stops mid-send leaves it for the sweeper. Only the holder saves the result. Failures are retried after 1, 5, 30, 120 and 360 minutes, then marked Failed.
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
    private final TransactionTemplate transactions;
    private NotificationPrintouts printouts;
    private final ScheduledExecutorService renewals = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "BaobabNotifyLease");
        thread.setDaemon(true);
        return thread;
    });
    /** Shortened by tests. */
    Duration leaseLength = LEASE;

    public NotificationDispatcher(NotificationDeliveryService deliveries, NotificationDocumentService notifications,
                                  NotificationChannelService channelRecords, NotificationChannels channels,
                                  NotificationRecipients recipients, BaobabDB db, BResourceRegistry registry, JdbcTemplate jdbc,
                                  @Qualifier("baobabNotificationExecutor") ThreadPoolTaskExecutor executor,
                                  BaobabNotificationProperties properties, EmailLayoutService emailLayout,
                                  PlatformTransactionManager transactionManager) {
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
        this.transactions = new TransactionTemplate(transactionManager);
    }

    private ObservationRegistry observations = ObservationRegistry.NOOP;

    @Autowired(required = false)
    void setObservations(ObservationRegistry observations) {
        this.observations = observations;
    }

    /** Hands deliveries to the workers; any the queue cannot take wait in the database for the sweeper. */
    public void submit(String tenant, List<String> names) {
        Observation cause = observations.getCurrentObservation();
        for (String name : names) {
            try {
                executor.execute(() -> TenantContext.runAs(TenantContext.system(tenant), () -> observed(cause, () -> dispatchQuietly(name))));
            } catch (TaskRejectedException full) {
                log.debug("Notification queue full; delivery {} waits for the sweeper", name);
                return;
            }
        }
    }

    /** How many deliveries of a notification have each status. */
    Map<String, Long> deliveryCounts(Object notificationId) {
        Map<String, Long> counts = new java.util.HashMap<>();
        jdbc.query("SELECT status, COUNT(*) FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY) + " WHERE notification = ? GROUP BY status",
                row -> { counts.put(row.getString(1), row.getLong(2)); }, notificationId);
        return counts;
    }

    /** Set on a notification while a batch still writes its deliveries for a large audience. */
    static final String AUDIENCE_PENDING = "audience_pending";

    /** Whether a batch is still writing this notification's deliveries. */
    private boolean audienceStillWriting(String notification) {
        return notifications.getDocument(BaobabConstants.Resources.NOTIFICATION, notification)
                .map(Notification::getDataJson).map(json -> json != null && json.contains("\"" + AUDIENCE_PENDING + "\":true")).orElse(false);
    }

    /** Settles a notification's status now: when its audience batch has written its last page. */
    public void settle(Notification notification) {
        rollUp(notification);
    }

    /** Picks up due retries, deliveries the queue could not take, and sends interrupted by a stopped server. */
    @Scheduled(fixedDelayString = "${baobab.notifications.sweep-interval-ms:60000}", initialDelayString = "${baobab.notifications.sweep-interval-ms:60000}")
    public void sweep() {
        // Takes due deliveries a page at a time (baobab.pages.size) while the workers' queue has room (baobab.notifications.queue-capacity),
        // never waiting on this scheduler thread. What doesn't fit stays saved for the next sweep.
        int page = com.baobab.core.persistence.BaobabPages.defaultSize();
        for (int round = 0; round < MAX_SWEEP_ROUNDS; round++) {
            Instant now = Instant.now();
            List<Map<String, Object>> due;
            try {
                due = jdbc.queryForList("SELECT name, tenant_id FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY) + " WHERE (status IN (?, ?) AND next_attempt_at <= ?)"
                                + " OR (status = ? AND lease_until < ?) ORDER BY next_attempt_at FETCH FIRST " + page + " ROWS ONLY",
                        NotificationStatus.QUEUED, NotificationStatus.RETRYING, java.sql.Timestamp.from(now),
                        NotificationStatus.SENDING, java.sql.Timestamp.from(now));
            } catch (org.springframework.dao.DataAccessException notReady) {
                return;   // the table is created by schema sync; nothing to send before that
            }
            int handed = 0;
            for (Map<String, Object> row : due) {
                if (!hasRoom()) return;
                String tenant = String.valueOf(row.get("tenant_id"));
                submit(tenant, List.of(String.valueOf(row.get("name"))));
                handed++;
            }
            if (due.size() < page || handed == 0) return;
        }
    }

    /** When each paced channel may send next, on this server. */
    private final Map<String, java.util.concurrent.atomic.AtomicLong> nextSend = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Keeps a channel to its Sends per second: each send takes the next free slot and the worker waits for it, so a
     * provider with a limit is never sent more than it takes. Messages wait saved; none is dropped.
     */
    private void pace(NotificationChannel account) {
        Object rate = account.fieldValue("sends_per_second");
        int perSecond;
        try {
            perSecond = rate == null || rate.toString().isBlank() ? 0 : (int) Double.parseDouble(rate.toString());
        } catch (NumberFormatException notANumber) {
            return;
        }
        if (perSecond <= 0) return;
        long gap = 1_000_000_000L / perSecond;
        long now = System.nanoTime();
        long slot = nextSend.computeIfAbsent(account.getName(), ignored -> new java.util.concurrent.atomic.AtomicLong(now))
                .getAndAccumulate(gap, (next, step) -> Math.max(next, now) + step);
        long wait = Math.max(slot, now) - now;
        if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait);
    }

    /** Whether the workers' queue can take more now. */
    private boolean hasRoom() {
        var pool = executor.getThreadPoolExecutor();
        return pool.getQueue().remainingCapacity() > 0;
    }

    /** One sweep hands over at most this many pages, then leaves the rest to the next. */
    private static final int MAX_SWEEP_ROUNDS = 50;

    /** Keeps a send in the trace of the request or job that asked for it. */
    private static void observed(Observation cause, Runnable work) {
        if (cause == null) work.run();
        else cause.scoped(work);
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
        DeliveryLease lease = DeliveryLease.claim(db, definition(), name, delivery.getStatus(),
                delivery.getAttempts() == null ? 0 : delivery.getAttempts(), leaseLength, renewals);
        if (lease == null) return;
        try (lease) {
            send(delivery, lease);
        }
    }

    private void send(NotificationDelivery delivery, DeliveryLease lease) {
        String name = delivery.getName();
        int attempt = lease.attempt();
        Notification notification = notifications.findById(delivery.getNotification()).orElse(null);
        String error = null;
        String leftOut = null;
        boolean retry = false;
        DeliveryResult result = null;
        Observation observation = Observation.createNotStarted(BaobabConstants.Metrics.NOTIFICATION_OBSERVATION, observations)
                .contextualName("notify " + delivery.getChannelType())
                .lowCardinalityKeyValue("channel", String.valueOf(delivery.getChannelType()))
                .highCardinalityKeyValue("delivery", String.valueOf(name))
                .highCardinalityKeyValue("attempt", String.valueOf(attempt)).start();
        try (Observation.Scope scope = observation.openScope()) {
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
                pace(account);
            }
            ChannelMessage message = message(delivery, notification);
            if (channel.html()) message = withBody(message, emailLayout.wrap(message));
            // The record's printout, made for this recipient at sending time, on channels that carry files.
            if (channel.attachments() && printouts != null) {
                NotificationPrintouts.Printout printout = printouts.printout(notification, message.recipient(), message.data());
                if (!printout.files().isEmpty()) message = withAttachments(message, printout.files());
                if (printout.leftOut() != null) {
                    // The recipient and whoever checks the delivery both learn the PDF is missing, and why.
                    leftOut = "Sent without the printout: " + printout.leftOut() + ".";
                    message = withBody(message, message.body() + (channel.html()
                            ? "<p style=\"color:#6b7280;font-size:12px\">The PDF printout could not be attached. Open the record to see it.</p>"
                            : "\n\nThe PDF printout could not be attached. Open the record to see it."));
                }
            }
            result = channel.send(message, settings);
        } catch (BaobabNotificationException refused) {
            observation.error(refused);
            error = refused.getMessage();
            retry = refused.isRetryable();
        } catch (Exception failed) {
            observation.error(failed);
            error = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
            retry = true;
        } finally {
            observation.stop();
        }

        String status = error == null ? NotificationStatus.SENT
                : retry && attempt < properties.getMaxAttempts() ? NotificationStatus.RETRYING : NotificationStatus.FAILED;
        if (!save(delivery, lease, status, result, error == null ? leftOut : error)) {
            log.warn("Notification delivery {} was taken over while attempt {} was sending ({}); that attempt's result is not saved and the message may arrive twice",
                    name, attempt, error == null ? "sent" : error);
            return;
        }
        if (error != null) log.info("Notification delivery {} ({}) failed, attempt {}: {}", name, delivery.getChannelType(), attempt, error);
        if (notification != null) rollUp(notification);
    }

    /** Saves how an attempt ended, unless someone else holds the delivery by now. */
    private boolean save(NotificationDelivery delivery, DeliveryLease lease, String status, DeliveryResult result, String error) {
        return Boolean.TRUE.equals(transactions.execute(transaction -> {
            // First, because it also locks the row until the rest is saved.
            if (!lease.release(status)) return false;
            NotificationDelivery current = deliveries.getDocument(BaobabConstants.Resources.NOTIFICATION_DELIVERY, delivery.getName()).orElse(delivery);
            if (NotificationStatus.SENT.equals(status)) {
                current.setSentAt(Instant.now());
                current.setProviderMessageId(result == null ? null : truncate(result.providerMessageId(), 240));
            } else if (NotificationStatus.RETRYING.equals(status)) {
                current.setNextAttemptAt(Instant.now().plus(BACKOFF[Math.min(lease.attempt() - 1, BACKOFF.length - 1)]));
            }
            current.setLastError(truncate(error, 2000));
            deliveries.save(current);
            return true;
        }));
    }

    @PreDestroy
    void stopRenewals() {
        renewals.shutdownNow();
    }

    @Autowired(required = false)
    void setPrintouts(NotificationPrintouts printouts) {
        this.printouts = printouts;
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

    private static ChannelMessage withAttachments(ChannelMessage m, List<com.baobab.core.notification.ChannelAttachment> files) {
        return new ChannelMessage(m.deliveryId(), m.notification(), m.tenant(), m.event(), m.recipient(), m.address(),
                m.subject(), m.body(), m.text(), m.actionUrl(), m.referenceType(), m.referenceName(), m.priority(), m.data(), files);
    }

    /** The notification is Sent when every delivery is, Failed when none is, Partly sent otherwise. */
    private void rollUp(Notification notification) {
        // Counted in the database over every delivery, however many people it reached.
        Map<String, Long> counts = deliveryCounts(notification.getId());
        if (counts.getOrDefault(NotificationStatus.QUEUED, 0L) + counts.getOrDefault(NotificationStatus.SENDING, 0L)
                + counts.getOrDefault(NotificationStatus.RETRYING, 0L) > 0) return;
        // Still writing deliveries for a large audience: its last page settles the status.
        if (audienceStillWriting(notification.getName())) return;
        long sent = counts.getOrDefault(NotificationStatus.SENT, 0L);
        long failed = counts.values().stream().mapToLong(Long::longValue).sum() - sent;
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

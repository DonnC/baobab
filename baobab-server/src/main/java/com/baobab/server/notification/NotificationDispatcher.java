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
            if (!queuedHere.add(name)) continue;   // already waiting for a worker on this server
            try {
                executor.execute(() -> {
                    try {
                        TenantContext.runAs(TenantContext.system(tenant), () -> observed(cause, () -> dispatchQuietly(name)));
                    } finally {
                        queuedHere.remove(name);
                        refillWhenDrained();
                    }
                });
            } catch (TaskRejectedException full) {
                queuedHere.remove(name);
                backlog.set(true);
                log.debug("Notification queue full; delivery {} waits for the sweeper", name);
                return;
            }
        }
    }

    /** How many deliveries of a notification have each status: read from the (workspace, notification, status) index. */
    Map<String, Long> deliveryCounts(Object notificationId) {
        Map<String, Long> counts = new java.util.HashMap<>();
        jdbc.query("SELECT status, COUNT(*) FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY)
                        + " WHERE tenant_id = ? AND notification = ? GROUP BY status",
                row -> { counts.put(row.getString(1), row.getLong(2)); }, TenantContext.requireTenantId(), notificationId);
        return counts;
    }

    /**
     * Which of these recipients already have a delivery of this notification, as "channel type|recipient": one query
     * per page through the (workspace, notification, recipient) index.
     */
    java.util.Set<String> written(Object notificationId, List<String> recipientKeys) {
        java.util.Set<String> found = new java.util.HashSet<>();
        List<String> keys = recipientKeys.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (keys.isEmpty()) return found;
        jdbc.query("SELECT channel_type, recipient FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY)
                        + " WHERE tenant_id = ? AND notification = ? AND recipient = ANY(?)",
                row -> { found.add(row.getString(1) + "|" + row.getString(2)); },
                TenantContext.requireTenantId(), notificationId, keys.toArray(String[]::new));
        return found;
    }

    /** How many people a notification has deliveries for, whatever channels each one has. */
    long peopleWritten(Object notificationId) {
        Long count = jdbc.queryForObject("SELECT COUNT(DISTINCT recipient) FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY)
                + " WHERE tenant_id = ? AND notification = ?", Long.class, TenantContext.requireTenantId(), notificationId);
        return count == null ? 0 : count;
    }

    /** Whether any delivery of a notification still waits or sends: one index probe, before anything is counted. */
    private boolean anyOpen(Object notificationId) {
        return !jdbc.queryForList("SELECT 1 FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY)
                        + " WHERE tenant_id = ? AND notification = ? AND status IN (?, ?, ?) FETCH FIRST 1 ROWS ONLY",
                TenantContext.requireTenantId(), notificationId,
                NotificationStatus.QUEUED, NotificationStatus.SENDING, NotificationStatus.RETRYING).isEmpty();
    }

    /** Set on a notification while a batch still writes its deliveries for a large audience. */
    static final String AUDIENCE_PENDING = "audience_pending";
    /** NotificationService's note of people a stopped large audience did not reach. */
    static final String NOT_REACHED_KEY = "audience_not_reached";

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
        // One sweep at a time on this server: the schedule and a refill after the queue drains may both ask.
        if (!sweeping.compareAndSet(false, true)) return;
        try {
            sweepOnce();
        } finally {
            sweeping.set(false);
        }
    }

    /**
     * Takes due deliveries a page at a time (baobab.pages.size) in (next attempt, name) order while the workers' queue has
     * room (baobab.notifications.queue-capacity), never waiting on this thread. Each page starts after the last one, so a
     * head of deliveries that cannot be handed over now never hides the rest. What doesn't fit stays saved, and the sweep
     * runs again as soon as the queue has drained, not only on the next interval.
     */
    private void sweepOnce() {
        List<Paced> paced = pacedAccounts();
        sweepShared(paced);
        for (Paced account : paced) feedLane(account);
    }

    /** One page of the shared sweep: its SQL and, in order, a value for each placeholder. */
    record DueQuery(String sql, List<Object> args) {}

    /** The due deliveries after (afterTime, afterName), leaving out the paced channels' own (they have their lanes). */
    static DueQuery dueQuery(String table, java.sql.Timestamp at, List<Paced> paced, String afterName, java.sql.Timestamp afterTime, int page) {
        String open = " WHERE status IN (?, ?, ?) AND ((status IN (?, ?) AND next_attempt_at <= ?) OR (status = ? AND lease_until < ?))";
        List<Object> args = new java.util.ArrayList<>(List.of(NotificationStatus.QUEUED, NotificationStatus.RETRYING, NotificationStatus.SENDING,
                NotificationStatus.QUEUED, NotificationStatus.RETRYING, at, NotificationStatus.SENDING, at));
        StringBuilder after = new StringBuilder();
        if (!paced.isEmpty() && paced.size() <= MOST_PACED_IN_SQL) {
            after.append(" AND (channel IS NULL OR NOT (");
            for (int i = 0; i < paced.size(); i++) {
                if (i > 0) after.append(" OR ");
                after.append("(tenant_id = ? AND channel = ?)");
                args.add(paced.get(i).tenant());
                args.add(paced.get(i).channel());
            }
            after.append("))");
        }
        if (afterName != null) {
            after.append(" AND (next_attempt_at > ? OR (next_attempt_at = ? AND name > ?))");
            args.addAll(List.of(afterTime, afterTime, afterName));
        }
        return new DueQuery("SELECT name, tenant_id, channel, next_attempt_at FROM " + table + open + after
                + " ORDER BY next_attempt_at, name FETCH FIRST " + page + " ROWS ONLY", args);
    }

    /** A channel with Sends per second, in its workspace: its deliveries go to its own lane, never the shared sweep. */
    record Paced(String tenant, String channel) {
        String key() {
            return laneKey(tenant, channel);
        }
    }

    /** Lanes and send rates are kept per workspace: two workspaces may each have a channel of the same name. */
    static String laneKey(String tenant, String channel) {
        return tenant + "/" + channel;
    }

    /** Channels with Sends per second, in every workspace; channels are few, and at most this many are read. */
    private static final int MOST_PACED = 1000;

    private List<Paced> pacedAccounts() {
        List<Paced> paced = new java.util.ArrayList<>();
        try {
            jdbc.query("SELECT tenant_id, name, additional_data FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_CHANNEL)
                    + " ORDER BY tenant_id, name FETCH FIRST " + MOST_PACED + " ROWS ONLY", row -> {
                Object data = row.getObject(3);
                if (data == null) return;
                Object rate;
                try {
                    rate = com.baobab.core.utils.BaobabJsonUtils.toMap(com.baobab.core.utils.BaobabJsonUtils.columnText(data)).get("sends_per_second");
                } catch (RuntimeException notJson) {
                    return;
                }
                if (rate == null || rate.toString().isBlank()) return;
                try {
                    if (Double.parseDouble(rate.toString()) >= 1) paced.add(new Paced(row.getString(1), row.getString(2)));
                } catch (NumberFormatException notANumber) {
                    // not paced
                }
            });
        } catch (org.springframework.dao.DataAccessException notReady) {
            // the table is created by schema sync
        }
        return paced;
    }

    /** Paced channels named in the shared sweep's SQL; past this many they are skipped as rows are read. */
    private static final int MOST_PACED_IN_SQL = 100;

    private void sweepShared(List<Paced> paced) {
        java.util.Set<String> pacedKeys = new java.util.HashSet<>();
        for (Paced account : paced) pacedKeys.add(account.key());
        int page = com.baobab.core.persistence.BaobabPages.defaultSize();
        Instant now = Instant.now();
        java.sql.Timestamp at = java.sql.Timestamp.from(now);
        java.sql.Timestamp afterTime = null;
        String afterName = null;
        backlog.set(false);
        for (int round = 0; round < MAX_SWEEP_ROUNDS; round++) {
            List<Map<String, Object>> due;
            try {
                DueQuery query = dueQuery(db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY), at, paced, afterName, afterTime, page);
                due = jdbc.queryForList(query.sql(), query.args().toArray());
            } catch (org.springframework.dao.DataAccessException notReady) {
                // Before schema sync the table is missing and there is nothing to send; any other failure is a bug to see.
                log.warn("Notification sweep could not read waiting deliveries: {}", notReady.getMostSpecificCause().getMessage());
                return;
            }
            for (Map<String, Object> row : due) {
                if (!hasRoom()) {
                    backlog.set(true);
                    return;
                }
                String tenant = String.valueOf(row.get("tenant_id"));
                if (row.get("channel") != null && pacedKeys.contains(laneKey(tenant, String.valueOf(row.get("channel"))))) continue;
                submit(tenant, List.of(String.valueOf(row.get("name"))));
            }
            if (due.size() < page) return;
            Map<String, Object> last = due.get(due.size() - 1);
            afterName = String.valueOf(last.get("name"));
            afterTime = last.get("next_attempt_at") instanceof java.sql.Timestamp stamp ? stamp
                    : last.get("next_attempt_at") == null ? null : java.sql.Timestamp.from(Instant.parse(String.valueOf(last.get("next_attempt_at"))));
            if (afterTime == null) return;   // an interrupted send has no next attempt; the next sweep takes the rest
        }
        backlog.set(true);   // more pages than one sweep takes: carry on when the queue drains
    }

    /** Deliveries handed to this server's workers and not finished yet, so a sweep never queues one twice. */
    private final java.util.Set<String> queuedHere = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Set when due deliveries were left because the queue was full; the queue draining then starts a sweep. */
    private final java.util.concurrent.atomic.AtomicBoolean backlog = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean sweeping = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.ExecutorService refills = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "BaobabNotifyRefill");
        thread.setDaemon(true);
        return thread;
    });

    /** Starts a sweep once the workers' queue is empty while deliveries are known to be waiting. */
    private void refillWhenDrained() {
        if (!backlog.get() || sweeping.get() || !executor.getThreadPoolExecutor().getQueue().isEmpty()) return;
        try {
            refills.execute(this::sweep);
        } catch (java.util.concurrent.RejectedExecutionException stopping) {
            // the server is stopping; the next start sweeps
        }
    }


    /** Lanes being fed now, so a lane that drains while it is fed is not fed twice at once. */
    private final java.util.Set<String> feeding = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Gives one paced channel's lane the deliveries it has room for, oldest first: one query of at most its free room,
     * on the (workspace, channel, next attempt) index of waiting deliveries. A full lane takes nothing and asks for no
     * sweep; it is fed again when it drains. So a backlog of any size costs one small read per lane refill.
     */
    private void feedLane(Paced account) {
        java.util.concurrent.ThreadPoolExecutor lane = lane(account.key());
        int room = lane.getQueue().remainingCapacity();
        if (room <= 0 || !feeding.add(account.key())) return;
        try {
            java.sql.Timestamp at = java.sql.Timestamp.from(Instant.now());
            // Those already in the lane come first in this order, so read past them.
            int read = room + lane.getQueue().size() + 1;
            List<String> due;
            try {
                due = jdbc.queryForList("SELECT name FROM " + db.table(BaobabConstants.Resources.NOTIFICATION_DELIVERY)
                                + " WHERE tenant_id = ? AND channel = ? AND status IN (?, ?, ?)"
                                + " AND ((status IN (?, ?) AND next_attempt_at <= ?) OR (status = ? AND lease_until < ?))"
                                + " ORDER BY next_attempt_at, name FETCH FIRST " + read + " ROWS ONLY", String.class,
                        account.tenant(), account.channel(), NotificationStatus.QUEUED, NotificationStatus.RETRYING, NotificationStatus.SENDING,
                        NotificationStatus.QUEUED, NotificationStatus.RETRYING, at, NotificationStatus.SENDING, at);
            } catch (org.springframework.dao.DataAccessException notReady) {
                return;
            }
            int given = 0;
            long now = System.currentTimeMillis();
            for (String name : due) {
                if (given >= room) break;
                if (inLane.contains(name)) continue;
                // Tried a moment ago and still due (it could not be claimed or sent): leave it to the next sweep, so a
                // delivery that cannot move never turns the lane into a loop of reads.
                Long tried = triedAt.get(name);
                if (tried != null && now - tried < REFEED_PAUSE_MS) continue;
                if (!onLane(account.tenant(), account.channel(), name)) break;   // full after all
                given++;
            }
        } finally {
            feeding.remove(account.key());
        }
    }

    /** When each paced channel may send next, on this server, by workspace and channel. */
    private final Map<String, java.util.concurrent.atomic.AtomicLong> nextSend = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Keeps a channel to its Sends per second: each send takes the next free slot and waits for it, so a provider with a
     * limit is never sent more than it takes. Only the channel's own lane waits (see {@link #lane}); the shared workers
     * never do. Messages wait saved; none is dropped.
     */
    private void pace(NotificationChannel account) {
        int perSecond = sendsPerSecond(account);
        if (perSecond <= 0) return;
        long gap = 1_000_000_000L / perSecond;
        long now = System.nanoTime();
        long slot = nextSend.computeIfAbsent(laneKey(account.getTenantId() == null ? TenantContext.requireTenantId() : account.getTenantId(), account.getName()), ignored -> new java.util.concurrent.atomic.AtomicLong(now))
                .getAndAccumulate(gap, (next, step) -> Math.max(next, now) + step);
        long wait = Math.max(slot, now) - now;
        if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait);
    }

    private static int sendsPerSecond(NotificationChannel account) {
        Object rate = account == null ? null : account.fieldValue("sends_per_second");
        try {
            return rate == null || rate.toString().isBlank() ? 0 : (int) Double.parseDouble(rate.toString());
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }

    /** Deliveries one paced channel's lane holds before the rest wait in the database. */
    static final int LANE_CAPACITY = 1000;
    /** Shortened by tests, before a lane is first used. */
    int laneCapacity = LANE_CAPACITY;
    /** One thread per paced channel on this server: its sends wait for their slot there, not on the shared workers. */
    private final Map<String, java.util.concurrent.ThreadPoolExecutor> lanes = new java.util.concurrent.ConcurrentHashMap<>();
    /** When a lane last tried each delivery; a delivery tried within {@link #REFEED_PAUSE_MS} is not fed again. */
    private final Map<String, Long> triedAt = new java.util.concurrent.ConcurrentHashMap<>();
    static final long REFEED_PAUSE_MS = 5_000;
    /** Deliveries waiting in a lane, so a sweep never adds one twice. */
    private final java.util.Set<String> inLane = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private java.util.concurrent.ThreadPoolExecutor lane(String account) {
        return lanes.computeIfAbsent(account, name -> {
            java.util.concurrent.ThreadPoolExecutor pool = new java.util.concurrent.ThreadPoolExecutor(1, 1, 60, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(laneCapacity), task -> {
                Thread thread = new Thread(task, "BaobabNotifyPaced-" + name);
                thread.setDaemon(true);
                return thread;
            });
            pool.allowCoreThreadTimeOut(true);
            return pool;
        });
    }

    /**
     * Moves a delivery on a paced channel to that channel's lane, unless already there. True when the lane has it (or it
     * waits in the database because the lane is full), so the shared worker goes on to other deliveries.
     */
    private boolean toLane(NotificationDelivery delivery, boolean onLane) {
        if (onLane || delivery.getChannel() == null) return false;
        NotificationChannel account = channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, delivery.getChannel()).orElse(null);
        if (sendsPerSecond(account) <= 0) return false;
        String name = delivery.getName();
        if (inLane.contains(name)) return true;
        // A full lane leaves it saved: the lane is fed again when it drains, and no sweep is asked for.
        onLane(TenantContext.requireTenantId(), delivery.getChannel(), name);
        return true;
    }

    /** Puts a delivery in its channel's lane; false when the lane is full (it waits saved) or already has it. */
    private boolean onLane(String tenant, String channel, String name) {
        if (!inLane.add(name)) return true;
        String key = laneKey(tenant, channel);
        try {
            lane(key).execute(() -> {
                long started = System.currentTimeMillis();
                triedAt.put(name, started);
                if (triedAt.size() > 10_000) triedAt.values().removeIf(at -> started - at >= REFEED_PAUSE_MS);
                try {
                    TenantContext.runAs(TenantContext.system(tenant), () -> {
                        try {
                            dispatch(name, true);
                        } catch (RuntimeException unexpected) {
                            log.warn("Notification delivery {} could not be processed: {}", name, unexpected.getMessage(), unexpected);
                        }
                    });
                } finally {
                    inLane.remove(name);
                    if (lane(key).getQueue().isEmpty()) feedWhenDrained(new Paced(tenant, channel));
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException full) {
            inLane.remove(name);
            return false;
        }
    }

    /** A lane that has emptied reads its next deliveries, on the refill thread, never the sending thread. */
    private void feedWhenDrained(Paced account) {
        if (feeding.contains(account.key())) return;
        try {
            refills.execute(() -> feedLane(account));
        } catch (java.util.concurrent.RejectedExecutionException stopping) {
            // the server is stopping; the next start sweeps
        }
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
        dispatch(name, false);
    }

    private void dispatch(String name, boolean onLane) {
        NotificationDelivery delivery = deliveries.getDocument(BaobabConstants.Resources.NOTIFICATION_DELIVERY, name).orElse(null);
        if (delivery == null) return;
        // A channel with Sends per second sends from its own lane, so it never holds the shared workers.
        if (toLane(delivery, onLane)) return;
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
        // While any delivery still waits, nothing is counted: one index probe per send, not a count of the whole audience.
        if (anyOpen(notification.getId())) return;
        // Still writing deliveries for a large audience: its last page settles the status.
        if (audienceStillWriting(notification.getName())) return;
        // Counted in the database over every delivery, however many people it reached, once all have finished.
        Map<String, Long> counts = deliveryCounts(notification.getId());
        var stored = notifications.findById(notification.getId());
        // People a large audience stopped before reaching count as not sent: a notice that reached nobody is Failed.
        long notReached = stored.map(Notification::getDataJson).filter(json -> json != null && json.contains(NOT_REACHED_KEY))
                .map(json -> BaobabJsonUtils.toMap(json).get(NOT_REACHED_KEY)).filter(Number.class::isInstance)
                .map(value -> ((Number) value).longValue()).orElse(0L);
        long sent = counts.getOrDefault(NotificationStatus.SENT, 0L);
        long all = counts.values().stream().mapToLong(Long::longValue).sum() + notReached;
        long failed = all - sent;
        // Everyone skipped it (muted, or no address): Suppressed, as for a small audience, not Failed.
        boolean allSkipped = all > 0 && notReached == 0 && counts.getOrDefault(NotificationStatus.SKIPPED, 0L) == all;
        String status = allSkipped ? NotificationStatus.SUPPRESSED
                : failed == 0 ? NotificationStatus.SENT : sent == 0 ? NotificationStatus.FAILED : NotificationStatus.PARTLY_SENT;
        // Compared with the stored status, so a later retry can turn Failed into Sent and two workers never both write.
        stored.map(Notification::getStatus)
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

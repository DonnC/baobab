package com.baobab.server.notification;

import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * One server's hold on a delivery while it sends it. The lease is renewed until {@link #close}, so no one else picks
 * up a slow send, and {@link #release} says whether this server still held it.
 */
@Slf4j
final class DeliveryLease implements AutoCloseable {
    /** A send still running after this long is stuck, so its lease is left to run out. */
    private static final Duration MAX_SEND = Duration.ofMinutes(15);

    private final BaobabDB db;
    private final BResourceDefinition definition;
    private final String name;
    private final String tenant = TenantContext.requireTenantId();
    private final int attempt;
    private final Duration length;
    private final Instant giveUp = Instant.now().plus(MAX_SEND);
    private Instant until;
    private boolean held = true;
    private ScheduledFuture<?> renewal;

    private DeliveryLease(BaobabDB db, BResourceDefinition definition, String name, int attempt, Duration length, Instant until) {
        this.db = db;
        this.definition = definition;
        this.name = name;
        this.attempt = attempt;
        this.length = length;
        this.until = until;
    }

    /** Takes the delivery while it still has this status and attempt count, or returns null. */
    static DeliveryLease claim(BaobabDB db, BResourceDefinition definition, String name, String status, int attempts,
                               Duration length, ScheduledExecutorService renewals) {
        Instant until = end(length);
        if (!db.updateIf(definition, name, Map.of("status", status, "attempts", attempts),
                Map.of("status", NotificationStatus.SENDING, "attempts", attempts + 1, "lease_until", until))) return null;
        DeliveryLease lease = new DeliveryLease(db, definition, name, attempts + 1, length, until);
        // Inside a caller's transaction the row stays locked, which keeps others out and would block a renewal.
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            long interval = Math.max(1, length.toMillis() / 3);
            lease.renewal = renewals.scheduleWithFixedDelay(lease::renew, interval, interval, TimeUnit.MILLISECONDS);
        }
        return lease;
    }

    int attempt() {
        return attempt;
    }

    private synchronized void renew() {
        if (!held) return;
        if (Instant.now().isAfter(giveUp)) {
            close();
            return;
        }
        try {
            Instant next = end(length);
            held = TenantContext.callAs(TenantContext.system(tenant), () -> db.updateIf(definition, name, mine(), Map.of("lease_until", next)));
            if (held) until = next;
        } catch (RuntimeException unavailable) {
            log.warn("The lease on notification delivery {} could not be renewed: {}", name, unavailable.getMessage());
        }
    }

    /** Ends the lease with a new status in one conditional update. False when someone else has the delivery now. */
    synchronized boolean release(String status) {
        close();
        if (!held) return false;
        Map<String, Object> changes = new HashMap<>();
        changes.put("status", status);
        changes.put("lease_until", null);
        held = false;
        return db.updateIf(definition, name, mine(), changes);
    }

    /** The end of the lease tells this claim from a later one that reached the same attempt count after a manual retry. */
    private Map<String, Object> mine() {
        return Map.of("status", NotificationStatus.SENDING, "attempts", attempt, "lease_until", until);
    }

    /** Milliseconds, which every database stores exactly, so the value can be compared. */
    private static Instant end(Duration length) {
        return Instant.now().plus(length).truncatedTo(ChronoUnit.MILLIS);
    }

    @Override
    public void close() {
        if (renewal != null) renewal.cancel(false);
    }
}

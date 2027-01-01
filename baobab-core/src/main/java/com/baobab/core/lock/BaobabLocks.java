package com.baobab.core.lock;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.shared.SharedLimits;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Locks shared by every server of the site (Redis), kept apart for each workspace. A lock has a lease, so a server that
 * stops cannot hold it for ever.
 *
 * <pre>{@code
 * // Only one server recalculates a project's totals at a time; the others skip.
 * Baobab.locks().withLock("task.totals." + project, Duration.ofSeconds(30), () -> recalculate(project));
 *
 * // Wait up to five seconds for the lock.
 * try (BaobabLock lock = Baobab.locks().acquire("stock." + item, Duration.ofSeconds(10), Duration.ofSeconds(5))
 *         .orElseThrow(() -> new BaobabConflictException("The item is being changed; try again."))) {
 *     ...
 * }
 *
 * // Once per hour across all servers, for example a reminder sweep that must not run twice at once.
 * Baobab.locks().once("billing.reminders", Duration.ofHours(1), this::sendReminders);
 *
 * // At most three at once across all servers: here three exports per person.
 * try (BaobabPermit place = Baobab.locks().perUser().tryPermit("billing.exports", 3, Duration.ofMinutes(10))
 *         .orElseThrow(() -> new BaobabConflictException("Your other exports are still running."))) {
 *     ...
 * }
 * }</pre>
 *
 * <p>For work that must never happen twice even after a crash, such as posting a payment, keep a database claim; a lock
 * only keeps work from running at the same time.
 */
public class BaobabLocks {

    private static final Logger log = LoggerFactory.getLogger(BaobabLocks.class);
    private static final String KIND = "lock";
    private static final String ONCE = "once";
    private static final long MIN_STEP_MILLIS = 20;
    private static final long MAX_STEP_MILLIS = 250;

    private final BaobabSharedStore store;
    private final SharedLimits limits;
    private final @Nullable String fixedScope;
    private final boolean perUser;
    private static final String PERMIT = "permit";
    /** Most places one name can hand out at once. */
    public static final int MAX_PERMITS = 10_000;

    public BaobabLocks(BaobabSharedStore store, SharedLimits limits) {
        this(store, limits, null, false);
    }

    private BaobabLocks(BaobabSharedStore store, SharedLimits limits, @Nullable String fixedScope, boolean perUser) {
        this.store = store;
        this.limits = limits;
        this.fixedScope = fixedScope;
        this.perUser = perUser;
    }

    /** The same locks shared by every workspace of the site, for work that is not about one workspace. */
    public BaobabLocks siteWide() {
        return new BaobabLocks(store, limits, SharedKeys.SITE, perUser);
    }

    /** Locks and permits of the signed-in person: each person has their own. */
    public BaobabLocks perUser() {
        return new BaobabLocks(store, limits, fixedScope, true);
    }

    /**
     * One of {@code atMost} places under {@code name} if one is free now, across every server: at most that many hold
     * one at once. Close the permit when the work ends; a server that stops loses its places when {@code lease} ends,
     * so give the longest the work may take.
     */
    public Optional<BaobabPermit> tryPermit(String name, int atMost, Duration lease) {
        if (atMost < 1 || atMost > MAX_PERMITS) {
            throw new BaobabValidationException("A permit allows between 1 and " + MAX_PERMITS + " at once.");
        }
        String checked = SharedKeys.checked(name, "permit name");
        String key = SharedKeys.of(scope(), PERMIT, checked, perUser ? "u:" + user() : "all");
        String holder = UUID.randomUUID().toString();
        Duration kept = limits.ttl(lease);
        return store.permitTake(key, holder, kept, atMost)
                ? Optional.of(new BaobabPermit(store, key, holder, checked, kept, atMost)) : Optional.empty();
    }

    private static String user() {
        String user = TenantContext.current().map(execution -> execution.userId()).orElse(null);
        if (user == null || user.isBlank()) {
            throw new BaobabValidationException("A per-person permit needs a signed-in person.");
        }
        return UUID.nameUUIDFromBytes(user.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** The lock if it is free now. */
    public Optional<BaobabLock> tryAcquire(String name, Duration lease) {
        Duration kept = limits.ttl(lease);
        String key = SharedKeys.of(scope(), KIND, SharedKeys.checked(name, "lock name"), "held");
        String token = UUID.randomUUID().toString();
        return store.setIfAbsent(key, token, kept) ? Optional.of(new BaobabLock(store, key, name, token, kept)) : Optional.empty();
    }

    /** The lock, waiting up to {@code waitUpTo} for it to become free. */
    public Optional<BaobabLock> acquire(String name, Duration lease, Duration waitUpTo) {
        long deadline = System.nanoTime() + Math.max(0, waitUpTo.toNanos());
        long step = MIN_STEP_MILLIS;
        while (true) {
            Optional<BaobabLock> lock = tryAcquire(name, lease);
            if (lock.isPresent() || System.nanoTime() >= deadline) return lock;
            try {
                Thread.sleep(Math.min(step, Math.max(1, (deadline - System.nanoTime()) / 1_000_000)));
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
            step = Math.min(MAX_STEP_MILLIS, step * 2);
        }
    }

    /**
     * Runs {@code work} while holding the lock, renewing the lease every third of it until the work ends, then
     * releases it. Empty when the lock was taken, without running the work.
     */
    public <T> Optional<T> withLock(String name, Duration lease, Supplier<T> work) {
        Optional<BaobabLock> acquired = tryAcquire(name, lease);
        if (acquired.isEmpty()) return Optional.empty();
        try (BaobabLock lock = acquired.get()) {
            Thread renewer = Thread.ofVirtual().name("baobab-lock-" + name).start(() -> renew(lock));
            try {
                return Optional.ofNullable(work.get());
            } finally {
                renewer.interrupt();
            }
        }
    }

    /** {@link #withLock(String, Duration, Supplier)} for work without a result; true when it ran. */
    public boolean withLock(String name, Duration lease, Runnable work) {
        return withLock(name, lease, () -> {
            work.run();
            return Boolean.TRUE;
        }).isPresent();
    }

    /**
     * Runs {@code action} unless it already ran under this key within {@code within}, on any server; true when it ran
     * now. When the action fails, the mark is removed so the next call tries again.
     */
    public boolean once(String key, Duration within, Runnable action) {
        String full = SharedKeys.of(scope(), ONCE, "mark", key);
        String token = UUID.randomUUID().toString();
        if (!store.setIfAbsent(full, token, limits.ttl(within))) return false;
        try {
            action.run();
            return true;
        } catch (RuntimeException | Error failed) {
            store.deleteIfEquals(full, token);
            throw failed;
        }
    }

    private static void renew(BaobabLock lock) {
        long every = Math.max(MIN_STEP_MILLIS, lock.lease().toMillis() / 3);
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(every);
            } catch (InterruptedException stop) {
                return;
            }
            if (!lock.renew()) {
                log.warn("Lock {} was lost before its work finished; the work may overlap with another server.", lock.name());
                return;
            }
        }
    }

    private String scope() {
        if (fixedScope != null) return fixedScope;
        String tenant = TenantContext.current().map(execution -> execution.tenantId()).orElse(null);
        if (tenant == null) throw new BaobabValidationException("A workspace lock needs a workspace; use siteWide() outside one.");
        return tenant;
    }
}

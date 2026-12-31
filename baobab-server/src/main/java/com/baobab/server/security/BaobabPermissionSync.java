package com.baobab.server.security;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.security.BaobabPermissionCache;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Carries permission changes between servers that share a database. A change bumps one counter
 * row after it commits. Before this server serves a cached permission, it reads the counter if it
 * has not done so in the last {@code baobab.security.permission-sync-seconds} (default 5; 0 turns
 * syncing off) and clears its cache when it moved. So a disabled user or removed grant stops
 * working everywhere within that time, and an idle server sends the database nothing.
 *
 * <p>With Redis, a change is also sent as the site event {@value #TOPIC}, so the other servers drop
 * their copies at once; the counter stays underneath for a server that missed the message. A burst of changes (an
 * import of users or roles) sends at most one message every {@value #SEND_EVERY_MILLIS} ms across all servers, plus
 * one after the last change, so the servers clear their caches a few times a second rather than once per record.
 */
@Component
public class BaobabPermissionSync {

    private static final Logger log = LoggerFactory.getLogger(BaobabPermissionSync.class);

    private final JdbcTemplate jdbc;
    private final BaobabPermissionCache cache;
    private final BaobabCaches caches;
    private final long intervalNanos;
    private final AtomicLong seen = new AtomicLong(-1);
    /** The most often a permission change is sent to the other servers. */
    static final long SEND_EVERY_MILLIS = 250;

    private com.baobab.core.coalesce.BaobabCoalescing coalescing;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void coalescing(com.baobab.core.coalesce.BaobabCoalescing coalescing) {
        this.coalescing = coalescing;
    }

    /** Site event sent after a permission change commits; carries nothing but the topic. */
    public static final String TOPIC = "baobab.permissions-changed";
    private volatile com.baobab.core.siteevent.BaobabSiteEvents siteEvents;
    private volatile long checkedAt;
    private volatile boolean ready;

    @Autowired
    public BaobabPermissionSync(JdbcTemplate jdbc, BaobabPermissionCache cache, ObjectProvider<BaobabCaches> caches,
                                @Value("${baobab.security.permission-sync-seconds:5}") double intervalSeconds) {
        this(jdbc, cache, caches.getIfAvailable(), intervalSeconds);
    }

    BaobabPermissionSync(JdbcTemplate jdbc, BaobabPermissionCache cache, BaobabCaches caches, double intervalSeconds) {
        this.jdbc = jdbc;
        this.cache = cache;
        this.caches = caches;
        this.intervalNanos = Math.round(Math.max(0, intervalSeconds) * 1_000_000_000L);
    }

    @Autowired(required = false)
    void siteEvents(com.baobab.core.siteevent.BaobabSiteEvents siteEvents) {
        this.siteEvents = siteEvents;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (intervalNanos == 0 || ready) {
            return;
        }
        prepare();
        ready = true;
        checkSafely();
        cache.beforeRead(this::checkIfDue);
    }

    @EventListener
    public void permissionsChanged(BaobabPermissionCache.PermissionsChanged ignored) {
        if (intervalNanos == 0) {
            return;
        }
        // This runs after the change commits but while the saving request still holds its connection, still in
        // transaction mode: a counter update there would keep the one counter row locked across every later
        // after-commit step, and permission changes would queue behind each other. A background task uses a connection
        // of its own, where the update commits at once, and the request gives its connection back without waiting.
        // This server's own cache is already cleared, before and after the commit, by BaobabPermissionCache.
        var runner = async;
        if (runner != null) {
            try {
                runner.run().name(TOPIC).background(this::announce);
                return;
            } catch (com.baobab.core.exception.BaobabAsyncException busy) {
                // The server's background tasks are full: announce here instead, which is slower but never lost.
            }
        }
        announce();
    }

    private com.baobab.core.async.BaobabAsync async;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void async(com.baobab.core.async.BaobabAsync async) {
        this.async = async;
    }

    /** Bumps the counter and tells the other servers. */
    void announce() {
        try {
            prepare();
            long before = generation();
            jdbc.update("UPDATE baobab_permission_generation SET generation = generation + 1 WHERE id = 1");
            // This server's own change is already applied here: skip it, unless another server's slipped in between.
            seen.compareAndSet(before, before + 1 == generation() ? before + 1 : before);
        } catch (DataAccessException failure) {
            // Other servers still catch up when their cache entries expire.
            log.warn("Could not announce a permission change to other servers: {}", failure.getMessage());
        }
        var events = siteEvents;
        if (events != null && events.sharedBetweenServers()) {
            try {
                Runnable send = () -> events.publishSiteWide(TOPIC, java.util.Map.of());
                var folding = coalescing;
                if (folding == null) send.run();
                else folding.named(TOPIC).siteWide().atMostEvery(java.time.Duration.ofMillis(SEND_EVERY_MILLIS)).run(send);
            } catch (RuntimeException failure) {
                // The counter still carries the change within the interval.
                log.warn("Could not send a permission change to other servers at once: {}", failure.getMessage());
            }
        }
    }

    /** Another server changed permissions: drop this server's copies now, without waiting for the counter. */
    @com.baobab.core.siteevent.BaobabOnSiteEvent(TOPIC)
    void changedElsewhere(com.baobab.core.siteevent.SiteEvent event) {
        // A message may stand for several servers' changes folded together, including another server's sent from here,
        // so this server's own messages clear too: at most one extra clear per window.
        if (intervalNanos == 0 || !ready) {
            return;
        }
        clearLocal();
        try {
            // The counter has moved already (it moves before the message is sent); note it so it is not cleared twice.
            seen.set(generation());
        } catch (RuntimeException unreadable) {
            // The next read checks the counter again.
        }
    }

    /** Reads the counter when the last read is older than the interval: one primary-key read at most that often. */
    void checkIfDue() {
        if (!ready || System.nanoTime() - checkedAt < intervalNanos) {
            return;
        }
        synchronized (this) {
            if (System.nanoTime() - checkedAt >= intervalNanos) {
                checkSafely();
            }
        }
    }

    /** Clears this server's cache when another server changed permissions since the last look. */
    void poll() {
        long current = generation();
        long previous = seen.getAndSet(current);
        if (previous >= 0 && previous != current) {
            clearLocal();
        }
    }

    private long generation() {
        return jdbc.queryForObject("SELECT generation FROM baobab_permission_generation WHERE id = 1", Long.class);
    }

    /** Document types permissions are loaded from; cached records of other types are left alone. */
    private static final java.util.regex.Pattern PERMISSION_RECORDS = java.util.regex.Pattern.compile(
            "(^|[\\[, ])(" + BaobabConstants.Resources.USER + "|" + BaobabConstants.Resources.ROLE + "|"
                    + BaobabConstants.Resources.ROLE_PERMISSION + "):");

    /**
     * Permissions are loaded from User, Role and RolePermission records, which this server also caches: those copies may
     * predate the other server's change (a user disabled there), so they are dropped with the permissions. Only those:
     * other records stay cached. A cache that cannot be walked is cleared whole.
     */
    private void clearLocal() {
        if (caches != null) {
            try {
                org.springframework.cache.Cache records = caches.shared(BaobabConstants.CacheRegions.DOCUMENTS);
                if (records.getNativeCache() instanceof com.github.benmanes.caffeine.cache.Cache<?, ?> caffeine) {
                    caffeine.asMap().keySet().removeIf(key -> PERMISSION_RECORDS.matcher(String.valueOf(key)).find());
                } else if (records.getNativeCache() instanceof java.util.Map<?, ?> map) {
                    map.keySet().removeIf(key -> PERMISSION_RECORDS.matcher(String.valueOf(key)).find());
                } else {
                    records.clear();
                }
            } catch (RuntimeException noSuchCache) {
                // Records are not cached here, so there is nothing to refresh.
            }
        }
        cache.clearLocal();
    }

    void prepare() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS baobab_permission_generation (id INTEGER PRIMARY KEY, generation BIGINT NOT NULL)");
        try {
            jdbc.update("INSERT INTO baobab_permission_generation (id, generation) SELECT 1, 0 WHERE NOT EXISTS "
                    + "(SELECT 1 FROM baobab_permission_generation WHERE id = 1)");
        } catch (DuplicateKeyException anotherServerWon) {
            // Two servers starting together both tried to create the row; one is enough.
        }
    }

    private void checkSafely() {
        try {
            poll();
            checkedAt = System.nanoTime();
        } catch (RuntimeException failure) {
            // Not marked as checked, so the next read tries again; a failed read clears the cache to stay safe.
            clearLocal();
            log.warn("Could not check for permission changes from other servers: {}", failure.getMessage());
        }
    }
}

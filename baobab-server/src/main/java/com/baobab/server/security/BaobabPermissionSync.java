package com.baobab.server.security;

import com.baobab.core.security.BaobabPermissionCache;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Carries permission changes between servers that share a database. A change bumps one counter
 * row after it commits; every server reads the counter every few seconds and clears its
 * permission cache when it moved, so a disabled user or removed grant stops working everywhere
 * within {@code baobab.security.permission-sync-seconds} (default 2; 0 turns syncing off).
 */
@Component
public class BaobabPermissionSync {

    private static final Logger log = LoggerFactory.getLogger(BaobabPermissionSync.class);

    private final JdbcTemplate jdbc;
    private final BaobabPermissionCache cache;
    private final long intervalMillis;
    private final AtomicLong seen = new AtomicLong(-1);
    private ScheduledExecutorService poller;

    public BaobabPermissionSync(JdbcTemplate jdbc, BaobabPermissionCache cache,
                                @Value("${baobab.security.permission-sync-seconds:2}") double intervalSeconds) {
        this.jdbc = jdbc;
        this.cache = cache;
        this.intervalMillis = Math.round(Math.max(0, intervalSeconds) * 1000);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (intervalMillis == 0 || poller != null) {
            return;
        }
        prepare();
        poller = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "baobab-permission-sync");
            thread.setDaemon(true);
            return thread;
        });
        poller.scheduleWithFixedDelay(this::pollSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    @EventListener
    public void permissionsChanged(BaobabPermissionCache.PermissionsChanged ignored) {
        if (intervalMillis == 0) {
            return;
        }
        try {
            prepare();
            jdbc.update("UPDATE baobab_permission_generation SET generation = generation + 1 WHERE id = 1");
        } catch (DataAccessException failure) {
            // Other servers still catch up when their cache entries expire.
            log.warn("Could not announce a permission change to other servers: {}", failure.getMessage());
        }
    }

    /** Clears this server's cache when another server changed permissions since the last look. */
    void poll() {
        long current = jdbc.queryForObject("SELECT generation FROM baobab_permission_generation WHERE id = 1", Long.class);
        long previous = seen.getAndSet(current);
        if (previous >= 0 && previous != current) {
            cache.clearLocal();
        }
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

    private void pollSafely() {
        try {
            poll();
        } catch (RuntimeException failure) {
            log.warn("Could not check for permission changes from other servers: {}", failure.getMessage());
        }
    }

    @PreDestroy
    public void stop() {
        if (poller != null) {
            poller.shutdownNow();
        }
    }
}

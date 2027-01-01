package com.baobab.server.bot;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.lock.BaobabLock;
import com.baobab.core.security.TenantContext;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every few seconds one server queues the runs whose next try is due: parked waits that timed out, try-laters, holds
 * that ended, runs whose visit was lost. It moves each run's next try forward first, so a run is queued once.
 */
@Component
class BotWaker {
    private static final Logger log = LoggerFactory.getLogger(BotWaker.class);
    static final int PAGE = 200;

    private final BotRecords records;
    private final BotService bots;
    private final BaobabSecurityBootstrapper tenants;

    BotWaker(BotRecords records, BotService bots, BaobabSecurityBootstrapper tenants) {
        this.records = records;
        this.bots = bots;
        this.tenants = tenants;
    }

    @Scheduled(fixedDelayString = "${baobab.bots.wake-interval:15000}", initialDelayString = "${baobab.bots.wake-delay:20000}")
    public void sweep() {
        Optional<BaobabLock> lock;
        try {
            lock = TenantContext.callAs(TenantContext.system(null), () -> Baobab.locks().siteWide().tryAcquire("bot-waker", Duration.ofMinutes(1)));
        } catch (RuntimeException notReady) {
            return;
        }
        if (lock.isEmpty()) return;
        try (BaobabLock ignored = lock.get()) {
            for (String tenant : tenants.seededTenants()) {
                try {
                    BotService.system(tenant, () -> wake(tenant, Instant.now()));
                } catch (DataAccessException notReady) {
                    return;
                } catch (RuntimeException failure) {
                    log.warn("Could not wake bot runs in {}: {}", tenant, failure.getMessage());
                }
            }
        }
    }

    /** Queues the workspace's due runs; returns how many. */
    int wake(String tenant, Instant now) {
        int woken = 0;
        for (BaobabDocument run : records.due(now, PAGE)) {
            records.updateRun(run.getName(), Map.of("wake_at", now.plus(BotService.SAFETY_NET)));
            bots.enqueue(tenant, run.getName());
            woken++;
        }
        return woken;
    }
}

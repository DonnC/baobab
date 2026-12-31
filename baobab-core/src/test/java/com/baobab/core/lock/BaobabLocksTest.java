package com.baobab.core.lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.MemorySharedStore;
import com.baobab.core.shared.SharedLimits;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BaobabLocksTest {

    private final BaobabLocks locks = new BaobabLocks(new MemorySharedStore(1_000), new SharedLimits(1_000, Duration.ofHours(1)));

    @BeforeEach
    void workspace() {
        TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void oneHolderAtATimeAndOnlyTheHolderReleases() {
        Optional<BaobabLock> first = locks.tryAcquire("stock.item-1", Duration.ofSeconds(10));
        assertThat(first).isPresent();
        assertThat(locks.tryAcquire("stock.item-1", Duration.ofSeconds(10))).isEmpty();
        assertThat(locks.tryAcquire("stock.item-2", Duration.ofSeconds(10))).isPresent();
        TenantContext.setCurrent(new TenantExecution("beta", "u1", Set.of(), false));
        assertThat(locks.tryAcquire("stock.item-1", Duration.ofSeconds(10))).as("other workspace").isPresent();
        TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
        first.get().close();
        assertThat(locks.tryAcquire("stock.item-1", Duration.ofSeconds(10))).isPresent();
    }

    @Test
    void aLostLeaseCannotBeRenewedOrReleaseTheNewHolder() throws Exception {
        BaobabLock old = locks.tryAcquire("l", Duration.ofMillis(100)).orElseThrow();
        Thread.sleep(150);
        BaobabLock fresh = locks.tryAcquire("l", Duration.ofSeconds(10)).orElseThrow();
        assertThat(old.renew()).isFalse();
        old.close();
        assertThat(locks.tryAcquire("l", Duration.ofSeconds(10))).as("still held by the new holder").isEmpty();
        fresh.close();
    }

    @Test
    void acquireWaitsForTheLock() throws Exception {
        BaobabLock held = locks.tryAcquire("l", Duration.ofSeconds(10)).orElseThrow();
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException ignored) {
            }
            held.close();
        });
        assertThat(locks.acquire("l", Duration.ofSeconds(10), Duration.ofSeconds(2))).isPresent();
        assertThat(locks.acquire("l", Duration.ofSeconds(10), Duration.ofMillis(100))).isEmpty();
    }

    @Test
    void withLockRenewsDuringLongWorkAndSkipsWhenTaken() {
        assertThat(locks.withLock("l", Duration.ofMillis(150), () -> {
            sleep(500);
            assertThat(locks.tryAcquire("l", Duration.ofSeconds(1))).as("held past its first lease").isEmpty();
            return "done";
        })).contains("done");
        assertThat(locks.tryAcquire("l", Duration.ofSeconds(1))).as("released after").isPresent();
        assertThat(locks.withLock("l", Duration.ofSeconds(1), () -> { })).isFalse();
    }

    @Test
    void onceRunsOncePerPeriodAndAgainAfterAFailure() {
        AtomicInteger runs = new AtomicInteger();
        assertThat(locks.once("reminders", Duration.ofMinutes(1), runs::incrementAndGet)).isTrue();
        assertThat(locks.once("reminders", Duration.ofMinutes(1), runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(1);
        assertThatThrownBy(() -> locks.once("broken", Duration.ofMinutes(1), () -> { throw new IllegalStateException("x"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(locks.once("broken", Duration.ofMinutes(1), runs::incrementAndGet)).isTrue();
    }

    @Test
    void siteWideLocksWorkOutsideAWorkspace() {
        TenantContext.clear();
        assertThat(locks.siteWide().tryAcquire("backup", Duration.ofSeconds(5))).isPresent();
        assertThatThrownBy(() -> locks.tryAcquire("backup", Duration.ofSeconds(5)))
                .isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void permitsAreCountedPerPersonAndGivenBackOnClose() {
        com.baobab.core.security.TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ana@example.com", java.util.Set.of(), false));
        try {
            var first = locks.perUser().tryPermit("billing.exports", 2, Duration.ofMinutes(1));
            var second = locks.perUser().tryPermit("billing.exports", 2, Duration.ofMinutes(1));
            assertThat(first).isPresent();
            assertThat(second).isPresent();
            assertThat(locks.perUser().tryPermit("billing.exports", 2, Duration.ofMinutes(1))).isEmpty();
            com.baobab.core.security.TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ben@example.com", java.util.Set.of(), false));
            assertThat(locks.perUser().tryPermit("billing.exports", 2, Duration.ofMinutes(1))).as("another person has their own").isPresent();
            com.baobab.core.security.TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ANA@example.com", java.util.Set.of(), false));
            first.get().close();
            first.get().close();
            assertThat(locks.perUser().tryPermit("billing.exports", 2, Duration.ofMinutes(1))).isPresent();
            assertThatThrownBy(() -> locks.tryPermit("billing.exports", 0, Duration.ofMinutes(1)))
                    .isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);
        } finally {
            com.baobab.core.security.TenantContext.clear();
        }
    }
}

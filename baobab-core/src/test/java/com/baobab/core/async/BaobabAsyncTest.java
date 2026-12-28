package com.baobab.core.async;

import com.baobab.core.exception.BaobabAsyncException;
import com.baobab.core.exception.BaobabAsyncException.Reason;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.BaobabExceptionLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BaobabAsyncTest {
    private final BaobabAsync engine = new BaobabAsync();

    @AfterEach
    void stop() {
        engine.stop();
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void everyTaskRunsAsThePersonWhoStartedIt() {
        List<String> seen = TenantContext.callAs(TenantContext.system("acme"), () -> {
            try (AsyncGroup group = engine.run().group()) {
                var first = group.fork(TenantContext::requireTenantId);
                var second = group.fork(TenantContext::requireTenantId);
                group.join();
                List<String> each = engine.run().eachOrFail(List.of(1, 2, 3), item -> TenantContext.requireTenantId());
                return List.of(first.get(), second.get(), each.get(0), each.get(2),
                        engine.run().call(TenantContext::requireTenantId).get());
            }
        });
        assertThat(seen).containsOnly("acme");
    }

    @Test
    void theFirstFailureStopsTheRestOfTheGroupAndIsThrownAsItIs() throws Exception {
        AtomicBoolean stopped = new AtomicBoolean();
        CountDownLatch slowStarted = new CountDownLatch(1);
        long started = System.nanoTime();
        try (AsyncGroup group = engine.run().group()) {
            group.fork(() -> {
                slowStarted.countDown();
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException interrupted) {
                    stopped.set(true);
                    throw interrupted;
                }
                return "late";
            });
            slowStarted.await(2, TimeUnit.SECONDS);
            group.fork(() -> {
                throw new BaobabValidationException("Amount is required.");
            });
            assertThatThrownBy(group::join).isInstanceOf(BaobabValidationException.class).hasMessage("Amount is required.");
        }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        Thread.sleep(200);
        assertThat(stopped).isTrue();
    }

    @Test
    void theTimeLimitStopsWorkThatRunsLonger() {
        long started = System.nanoTime();
        try (AsyncGroup group = engine.run().name("bank.balance").within(Duration.ofMillis(200)).group()) {
            group.fork(() -> {
                Thread.sleep(10_000);
                return 1;
            });
            assertThatThrownBy(group::join).isInstanceOfSatisfying(BaobabAsyncException.class, timedOut -> {
                assertThat(timedOut.getReason()).isEqualTo(Reason.TIMED_OUT);
                assertThat(timedOut.getStatusCode()).isEqualTo(504);
                assertThat(timedOut.getMessage()).isEqualTo("bank.balance took longer than 200 ms and was stopped.");
            });
        }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

        Outcome<String> rate = engine.run().within(Duration.ofMillis(100)).call(() -> {
            Thread.sleep(5_000);
            return "fresh";
        });
        assertThat(rate.timedOut()).isTrue();
        assertThat(rate.orElse("last known")).isEqualTo("last known");
    }

    @Test
    void eachRunsAFewAtATimeAndKeepsEveryOutcomeInOrder() {
        AtomicInteger running = new AtomicInteger(), most = new AtomicInteger();
        List<Integer> items = IntStream.rangeClosed(1, 12).boxed().toList();
        List<Outcome<Integer>> outcomes = engine.run().limit(3).each(items, item -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                Thread.sleep(30);
                if (item == 5) throw new IllegalStateException("number five is broken");
                return item * 10;
            } finally {
                running.decrementAndGet();
            }
        });
        assertThat(most.get()).isLessThanOrEqualTo(3);
        assertThat(outcomes).hasSize(12);
        assertThat(outcomes.get(0).get()).isEqualTo(10);
        assertThat(outcomes.get(11).get()).isEqualTo(120);
        assertThat(outcomes.get(4).failed()).isTrue();
        assertThat(outcomes.get(4).failure().orElseThrow()).isInstanceOfSatisfying(BaobabAsyncException.class,
                failed -> assertThat(failed.getReason()).isEqualTo(Reason.FAILED));
        assertThatThrownBy(() -> outcomes.get(4).get()).hasMessageContaining("number five is broken");
    }

    @Test
    void aNameKeepsToItsLimitWhoeverStartsIt() throws Exception {
        BaobabAsync limited = new BaobabAsync(500, BaobabAsync.parseLimits("crm.push:2"), null, null);
        AtomicInteger running = new AtomicInteger(), most = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(6);
        try {
            for (int i = 0; i < 6; i++) {
                limited.run().name("crm.push").background(() -> {
                    most.accumulateAndGet(running.incrementAndGet(), Math::max);
                    Thread.sleep(50);
                    running.decrementAndGet();
                    done.countDown();
                });
            }
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(most.get()).isEqualTo(2);
        } finally {
            limited.stop();
        }
        assertThatThrownBy(() -> BaobabAsync.parseLimits("crm.push:lots")).isInstanceOf(BaobabConfigurationException.class);
    }

    @Test
    void aFullServerRefusesBackgroundWorkInsteadOfRunningItOnTheCaller() throws Exception {
        BaobabAsync small = new BaobabAsync(1, Map.of(), null, null);
        CountDownLatch release = new CountDownLatch(1);
        try {
            small.run().background(() -> release.await(5, TimeUnit.SECONDS));
            assertThatThrownBy(() -> small.run().name("sms.send").background(() -> {}))
                    .isInstanceOfSatisfying(BaobabAsyncException.class, busy -> {
                        assertThat(busy.getReason()).isEqualTo(Reason.BUSY);
                        assertThat(busy.getStatusCode()).isEqualTo(503);
                    });
            release.countDown();
            long until = System.currentTimeMillis() + 2000;
            while (small.backgroundInUse() > 0 && System.currentTimeMillis() < until) Thread.sleep(10);
            assertThat(small.backgroundInUse()).isZero();
        } finally {
            small.stop();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBackgroundFailureGoesToTheExceptionLog() {
        BaobabExceptionLogger logger = mock(BaobabExceptionLogger.class);
        ObjectProvider<BaobabExceptionLogger> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(logger);
        BaobabAsync logged = new BaobabAsync(10, Map.of(), null, provider);
        try {
            logged.run().name("crm.push").background(() -> {
                throw new IllegalStateException("CRM said no");
            });
            verify(logger, timeout(2000)).logAsync(any());
        } finally {
            logged.stop();
        }
    }

    @Test
    void afterCommitWaitsForTheCommitAndNeverRunsAfterARollback() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        engine.run().name("crm.push").afterCommit(ran::countDown);
        List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
        assertThat(ran.await(100, TimeUnit.MILLISECONDS)).isFalse();
        // A rollback never calls afterCommit.
        registered.forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        assertThat(ran.await(100, TimeUnit.MILLISECONDS)).isFalse();
        registered.forEach(TransactionSynchronization::afterCommit);
        assertThat(ran.await(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aBurstFromOneWorkspaceNeverHoldsUpAnother() throws Exception {
        BaobabAsync fair = new BaobabAsync(500, BaobabAsync.parseLimits("crm.push:1"), null, null);
        List<String> order = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        CountDownLatch done = new CountDownLatch(21);
        try {
            TenantContext.runAs(TenantContext.system("busy"), () -> {
                for (int i = 0; i < 20; i++) {
                    fair.run().name("crm.push").background(() -> {
                        Thread.sleep(20);
                        order.add("busy");
                        done.countDown();
                    });
                }
            });
            TenantContext.runAs(TenantContext.system("quiet"), () -> fair.run().name("crm.push").background(() -> {
                order.add("quiet");
                done.countDown();
            }));
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            // The quiet workspace's one task runs on the next turn, not after the busy workspace's twenty.
            assertThat(order.indexOf("quiet")).isLessThanOrEqualTo(2);
        } finally {
            fair.stop();
        }
    }

    @Test
    void workWaitingTooLongMakesTheNameFullAndTheRunChoosesWhatHappens() throws Exception {
        BaobabAsync engine = new BaobabAsync(500, BaobabAsync.parseLimits("crm.push:1"), null, null);
        engine.queueWait(Duration.ofMillis(100));
        CountDownLatch release = new CountDownLatch(1);
        try {
            engine.run().name("crm.push").background(() -> release.await(5, TimeUnit.SECONDS));
            engine.run().name("crm.push").background(() -> {});
            Thread.sleep(250);
            assertThat(engine.full("crm.push")).isTrue();
            assertThat(engine.waiting("crm.push")).isEqualTo(1);
            assertThatThrownBy(() -> engine.run().name("crm.push").background(() -> {}))
                    .isInstanceOfSatisfying(BaobabAsyncException.class, busy -> assertThat(busy.getReason()).isEqualTo(Reason.BUSY));
            Thread caller = Thread.currentThread();
            AtomicBoolean here = new AtomicBoolean();
            engine.run().name("crm.push").whenFull(AsyncRun.WhenFull.RUN_HERE).background(() -> here.set(Thread.currentThread() == caller));
            assertThat(here).isTrue();
            // WAIT starts it once there is room again.
            CountDownLatch waited = new CountDownLatch(1);
            new Thread(() -> {
                try { Thread.sleep(200); } catch (InterruptedException ignored) { }
                release.countDown();
            }).start();
            engine.run().name("crm.push").within(Duration.ofSeconds(3)).whenFull(AsyncRun.WhenFull.WAIT).background(waited::countDown);
            assertThat(waited.await(3, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            engine.stop();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void workWhoseTimeRunsOutWhileItWaitsNeverRunsAndIsReported() throws Exception {
        BaobabExceptionLogger logger = mock(BaobabExceptionLogger.class);
        ObjectProvider<BaobabExceptionLogger> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(logger);
        BaobabAsync engine = new BaobabAsync(500, BaobabAsync.parseLimits("crm.push:1"), null, provider);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean ran = new AtomicBoolean();
        try {
            engine.run().name("crm.push").within(Duration.ofSeconds(5)).background(() -> release.await(5, TimeUnit.SECONDS));
            engine.run().name("crm.push").within(Duration.ofMillis(100)).background(() -> ran.set(true));
            verify(logger, timeout(2000)).logAsync(any());
            release.countDown();
            Thread.sleep(200);
            assertThat(ran).isFalse();
            long until = System.currentTimeMillis() + 2000;
            while (engine.backgroundInUse() > 0 && System.currentTimeMillis() < until) Thread.sleep(10);
            assertThat(engine.backgroundInUse()).isZero();
        } finally {
            release.countDown();
            engine.stop();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aJobRunsInMemoryAndBecomesABackgroundJobWhenTheServerIsFull() throws Exception {
        com.baobab.core.job.JobManager jobs = mock(com.baobab.core.job.JobManager.class);
        CountDownLatch ran = new CountDownLatch(1);
        List<String> as = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        when(jobs.inMemory(any(), any(), any())).thenReturn(() -> {
            as.add(TenantContext.requireTenantId());
            ran.countDown();
        });
        ObjectProvider<com.baobab.core.job.JobManager> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jobs);
        BaobabAsync small = new BaobabAsync(1, Map.of(), null, null);
        small.setJobs(provider);
        CountDownLatch release = new CountDownLatch(1);
        try {
            TenantContext.runAs(TenantContext.system("acme"), () -> small.run().job("crmSync", "push", Map.of("invoice", "INV-1")));
            assertThat(ran.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(as).containsExactly("acme");
            small.run().background(() -> release.await(5, TimeUnit.SECONDS));
            TenantContext.runAs(TenantContext.system("acme"), () -> small.run().job("crmSync", "push", Map.of("invoice", "INV-2")));
            verify(jobs).enqueue("crmSync", "push", Map.of("invoice", "INV-2"));
        } finally {
            release.countDown();
            small.stop();
        }
    }

    @Test
    void theHooksLimitFollowsTheDatabasePoolUnlessSet() {
        assertThat(BaobabAsync.hooksLimitFor(14)).isEqualTo(7);
        assertThat(BaobabAsync.hooksLimitFor(3)).isEqualTo(2);
        assertThat(BaobabAsync.hooksLimitFor(40)).isEqualTo(20);
    }

    @Test
    void badSettingsAreRefusedInPlainWords() {
        assertThatThrownBy(() -> engine.run().name("has spaces")).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> engine.run().within(Duration.ofHours(2))).isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("background job");
        assertThatThrownBy(() -> engine.run().limit(500)).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> engine.run().each(IntStream.range(0, 10_001).boxed().toList(), item -> item))
                .isInstanceOf(BaobabValidationException.class);
    }
}

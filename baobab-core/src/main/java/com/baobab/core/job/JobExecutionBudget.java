package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.*;
import static com.baobab.core.utils.BaobabConstants.JobFields.*;

/** Interrupt on expiry, but retain the worker and database fence until user code actually exits. */
final class JobExecutionBudget implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final long started = System.nanoTime();
    private final Long remainingMillis;
    private final ScheduledFuture<?> alarm;
    private boolean active = true;
    private volatile boolean expired;
    JobExecutionBudget(BackgroundJob job, ScheduledExecutorService timers) {
        Number limit = (Number) job.getData().get(TIMEOUT_MILLIS);
        Number used = (Number) job.getData().getOrDefault(EXECUTION_MILLIS, 0L);
        remainingMillis = limit == null ? null : Math.max(0, limit.longValue() - used.longValue());
        if (remainingMillis != null && remainingMillis == 0) throw new com.baobab.core.exception.BaobabJobException(com.baobab.core.exception.BaobabJobException.Reason.TIMEOUT, "Job execution duration exceeded");
        alarm = remainingMillis == null ? null : timers.schedule(() -> {
            synchronized (this) { if (active) { expired = true; owner.interrupt(); } }
        }, remainingMillis, TimeUnit.MILLISECONDS);
    }
    boolean expired() { return expired || remainingMillis != null && TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= remainingMillis; }
    void check() { if (expired()) throw new com.baobab.core.exception.BaobabJobException(com.baobab.core.exception.BaobabJobException.Reason.TIMEOUT, "Job execution duration exceeded"); }
    Optional<Duration> remaining() { return remainingMillis == null ? Optional.empty() : Optional.of(Duration.ofMillis(Math.max(0, remainingMillis - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)))); }
    @Override public synchronized void close() {
        active = false;
        if (alarm != null) alarm.cancel(false);
        if (expired) Thread.interrupted();
    }
}

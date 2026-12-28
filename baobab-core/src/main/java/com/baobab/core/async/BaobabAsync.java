package com.baobab.core.async;

import com.baobab.core.context.BaobabExecution;
import com.baobab.core.exception.BaobabAsyncException;
import com.baobab.core.exception.BaobabAsyncException.Reason;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.service.BaobabExceptionLogger;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The engine behind {@code Baobab.async()}: runs work on virtual threads as the person who started it (workspace, user,
 * permissions, audit details and the request id in the logs), with a time limit, limits per name, metrics
 * ({@code baobab.async}, by name and outcome) and failures of background work in the Exception Log.
 *
 * <p>For work that mostly waits: other systems, the database, files. Work that keeps a processor busy, or must
 * survive a restart or be retried, is a background job.</p>
 */
@Component
@Slf4j
public class BaobabAsync {
    /** The time limit when none is given. */
    public static final Duration DEFAULT_LIMIT = Duration.ofSeconds(30);
    /** The longest time limit work may have; longer work is a background job. */
    public static final Duration LONGEST = Duration.ofHours(1);
    /** The most items of one {@code each} running at the same time. */
    public static final int MOST_AT_ONCE = 100;
    /** The most items one {@code each} takes, and the most tasks one group forks. */
    public static final int MOST_ITEMS = 10_000;
    /** Limits for the framework's own names; {@code baobab.async.limits} changes them. */
    static final Map<String, Integer> BUILT_IN_LIMITS = Map.of("hooks", 20, "reports.setup", 1, "tree.fill", 1);

    private final ExecutorService threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("baobab-async-", 0).factory());
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("baobab-async-timer").factory());
    private final Semaphore background;
    private final int backgroundLimit;
    private final Map<String, Integer> limits;
    private final Map<String, Semaphore> lanes = new ConcurrentHashMap<>();
    private final BaobabMetrics metrics;
    private final ObjectProvider<BaobabExceptionLogger> exceptionLogger;

    /** For tests and code outside Spring: the defaults, no metrics, failures only in the server log. */
    public BaobabAsync() {
        this(500, Map.of(), null, null);
    }

    public BaobabAsync(int backgroundLimit, Map<String, Integer> limits, BaobabMetrics metrics,
                       ObjectProvider<BaobabExceptionLogger> exceptionLogger) {
        this.backgroundLimit = Math.max(1, backgroundLimit);
        this.background = new Semaphore(this.backgroundLimit);
        Map<String, Integer> merged = new HashMap<>(BUILT_IN_LIMITS);
        limits.forEach((name, limit) -> merged.put(name.toLowerCase(Locale.ROOT), limit));
        this.limits = Map.copyOf(merged);
        this.metrics = metrics;
        this.exceptionLogger = exceptionLogger;
    }

    @Autowired
    public BaobabAsync(@Value("${baobab.async.background-limit:500}") int backgroundLimit,
                       @Value("${baobab.async.limits:}") String limits,
                       ObjectProvider<BaobabMetrics> metrics, ObjectProvider<BaobabExceptionLogger> exceptionLogger) {
        this(backgroundLimit, parseLimits(limits), metrics.getIfAvailable(), exceptionLogger);
    }

    /** {@code crm.push:10,hooks:20}: how many of each name may run at once on this server. */
    static Map<String, Integer> parseLimits(String text) {
        Map<String, Integer> limits = new HashMap<>();
        if (text == null || text.isBlank()) return limits;
        for (String part : text.split(",")) {
            String entry = part.trim();
            if (entry.isEmpty()) continue;
            int colon = entry.lastIndexOf(':');
            try {
                int limit = colon < 1 ? -1 : Integer.parseInt(entry.substring(colon + 1).trim());
                if (limit < 1 || limit > 1000) throw new NumberFormatException();
                limits.put(entry.substring(0, colon).trim(), limit);
            } catch (NumberFormatException wrong) {
                throw new com.baobab.core.exception.BaobabConfigurationException("baobab.async.limits: \"" + entry
                        + "\" is not name:limit with a limit from 1 to 1000, such as crm.push:10.");
            }
        }
        return limits;
    }

    /** A new run with the defaults: name {@code async}, a 30-second limit. */
    public AsyncRun run() {
        return new AsyncRun(this, "async", DEFAULT_LIMIT, 0);
    }

    /** How many background tasks may be waiting or running on this server at once. */
    public int backgroundLimit() {
        return backgroundLimit;
    }

    /** How many background tasks are waiting or running now. */
    public int backgroundInUse() {
        return backgroundLimit - background.availablePermits();
    }

    /** Work that may throw. */
    @FunctionalInterface
    public interface Task<T> {
        T call() throws Exception;
    }

    /** Work on one item that may throw. */
    @FunctionalInterface
    public interface Step<I, T> {
        T apply(I item) throws Exception;
    }

    /** Work without a result that may throw. */
    @FunctionalInterface
    public interface Work {
        void run() throws Exception;
    }

    /** Work that has started: its result, and a way to stop it. */
    static final class Running<T> {
        final CompletableFuture<T> result = new CompletableFuture<>();
        volatile Future<?> thread;
        final AtomicBoolean timedOut = new AtomicBoolean();

        void cancel() {
            result.cancel(false);
            Future<?> started = thread;
            if (started != null) started.cancel(true);
        }
    }

    /**
     * Starts {@code work} on its own virtual thread in {@code context}. It waits for the name's limit and
     * {@code extra} (an {@code each}'s own limit) before it begins. {@code onFailure} runs in the context, on the
     * same thread, when the work throws or is stopped for its time limit.
     */
    <T> Running<T> start(String name, BaobabExecution context, Task<T> work, Semaphore extra,
                         Consumer<BaobabException> onFailure, Runnable finished) {
        Running<T> running = new Running<>();
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        Semaphore lane = lane(name);
        try {
            running.thread = threads.submit(() -> {
                Thread.currentThread().setName("baobab-async-" + name);
                if (mdc != null) MDC.setContextMap(mdc);
                long started = System.nanoTime();
                String outcome = "ok";
                boolean laneHeld = false, extraHeld = false;
                try {
                    if (lane != null) { lane.acquire(); laneHeld = true; }
                    if (extra != null) { extra.acquire(); extraHeld = true; }
                    if (running.result.isDone()) return;
                    T value = context.call(work::call);
                    running.result.complete(value);
                } catch (Throwable thrown) {
                    BaobabException failure = running.timedOut.get() ? timedOut(name, null, thrown) : failure(name, thrown);
                    outcome = running.timedOut.get() ? "timed_out" : "failed";
                    running.result.completeExceptionally(failure);
                    if (onFailure != null) {
                        try {
                            context.run(() -> onFailure.accept(failure));
                        } catch (RuntimeException reporting) {
                            log.warn("Could not report the failure of {}: {}", name, reporting.getMessage());
                        }
                    }
                } finally {
                    if (extraHeld) extra.release();
                    if (laneHeld) lane.release();
                    record(name, outcome, started);
                    MDC.clear();
                    if (finished != null) finished.run();
                }
            });
        } catch (RuntimeException refused) {
            if (finished != null) finished.run();
            throw new BaobabAsyncException(Reason.BUSY, name, name + " could not start: the server is stopping.", refused);
        }
        return running;
    }

    /** Stops {@code running} after {@code limit}, marking it timed out; the timer is dropped when it ends first. */
    void stopAfter(Running<?> running, Duration limit) {
        var stop = timer.schedule(() -> {
            if (!running.result.isDone()) {
                running.timedOut.set(true);
                Future<?> thread = running.thread;
                if (thread != null) thread.cancel(true);
            }
        }, limit.toMillis(), TimeUnit.MILLISECONDS);
        running.result.whenComplete((value, failure) -> stop.cancel(false));
    }

    /** Takes a place for one background task, or refuses when the server already has its limit. */
    void takeBackgroundPlace(String name) {
        if (!background.tryAcquire()) {
            count(name, "busy");
            throw new BaobabAsyncException(Reason.BUSY, name, name + " was not started: the server already has "
                    + backgroundLimit + " background tasks (baobab.async.background-limit).");
        }
    }

    void releaseBackgroundPlace() {
        background.release();
    }

    /** Puts a background failure in the Exception Log, or the server log without one. */
    void report(String name, BaobabException failure) {
        BaobabExceptionLogger logger = exceptionLogger == null ? null : exceptionLogger.getIfAvailable();
        if (logger == null) {
            log.warn("Background task {} failed: {}", name, failure.getMessage(), failure);
            return;
        }
        try {
            logger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder("Background task failed: " + name)
                    .source("async")
                    .throwable(failure.getCause() == null ? failure : failure.getCause())
                    .message(failure.getMessage())
                    .build());
        } catch (RuntimeException loggingFailure) {
            log.warn("Background task {} failed ({}), and its Exception Log entry could not be queued: {}",
                    name, failure.getMessage(), loggingFailure.getMessage());
        }
    }

    static BaobabException failure(String name, Throwable thrown) {
        Throwable cause = thrown instanceof java.util.concurrent.CompletionException && thrown.getCause() != null ? thrown.getCause() : thrown;
        if (cause instanceof BaobabException baobab) return baobab;
        if (cause instanceof InterruptedException) {
            return new BaobabAsyncException(Reason.INTERRUPTED, name, name + " was interrupted.", cause);
        }
        return new BaobabAsyncException(Reason.FAILED, name, name + " failed: " + cause.getMessage(), cause);
    }

    static BaobabAsyncException timedOut(String name, Duration limit, Throwable cause) {
        return new BaobabAsyncException(Reason.TIMED_OUT, name, name + " took longer than "
                + (limit == null ? "its limit" : words(limit)) + " and was stopped.", cause);
    }

    static String words(Duration limit) {
        if (limit.toMillis() < 1000) return limit.toMillis() + " ms";
        if (limit.toSeconds() < 120) return limit.toSeconds() + " seconds";
        return limit.toMinutes() + " minutes";
    }

    private Semaphore lane(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        Integer limit = limits.get(key);
        if (limit == null || limit <= 0) return null;
        return lanes.computeIfAbsent(key, ignored -> new Semaphore(limit, true));
    }

    private void record(String name, String outcome, long started) {
        if (metrics == null) return;
        try {
            metrics.recordTimer("baobab.async", (System.nanoTime() - started) / 1_000_000L, Map.of("name", name, "outcome", outcome));
        } catch (RuntimeException ignored) {
            // Metrics never fail the work.
        }
    }

    private void count(String name, String outcome) {
        if (metrics == null) return;
        try {
            metrics.incrementCounter("baobab.async", Map.of("name", name, "outcome", outcome));
        } catch (RuntimeException ignored) {
            // Metrics never fail the work.
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
        threads.shutdownNow();
    }
}

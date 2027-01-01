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
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import java.util.concurrent.atomic.LongAdder;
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
    /** Background tasks waiting or running on a server when none is configured. */
    public static final int DEFAULT_BACKGROUND_LIMIT = 5000;
    /** The most items of one {@code each} running at the same time. */
    public static final int MOST_AT_ONCE = 100;
    /** The most items one {@code each} takes, and the most tasks one group forks. */
    public static final int MOST_ITEMS = 10_000;
    /** Limits for the framework's own names; {@code baobab.async.limits} changes them. */
    static final Map<String, Integer> BUILT_IN_LIMITS = Map.of("hooks", 7, "reports.setup", 1, "tree.fill", 1);

    /**
     * Async hooks often read or write records, and each of those borrows a connection from the main pool. Running
     * more hooks at once than half the pool would let a burst of hooks keep saves and lists waiting for a connection,
     * so the hooks limit follows the pool unless {@code baobab.async.limits} names it.
     */
    static int hooksLimitFor(int mainPoolSize) {
        return Math.max(2, mainPoolSize / 2);
    }

    private final ExecutorService threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("baobab-async-", 0).factory());
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("baobab-async-timer").factory());
    private final Semaphore background;
    private final int backgroundLimit;
    private final Map<String, Integer> limits;
    private final Map<String, Lane> lanes = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> notices = new ConcurrentHashMap<>();
    private ObjectProvider<com.baobab.core.job.JobManager> jobs;
    private volatile Duration queueWait = Duration.ofSeconds(30);
    private final BaobabMetrics metrics;
    private final ObjectProvider<BaobabExceptionLogger> exceptionLogger;

    /** For tests and code outside Spring: the defaults, no metrics, failures only in the server log. */
    public BaobabAsync() {
        this(DEFAULT_BACKGROUND_LIMIT, Map.of(), null, null);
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
        timer.scheduleAtFixedRate(this::flushNotices, 1, 1, TimeUnit.MINUTES);
    }

    @Autowired
    public BaobabAsync(@Value("${baobab.async.background-limit:5000}") int backgroundLimit,
                       @Value("${baobab.async.limits:}") String limits,
                       @Value("${baobab.datasource.maximum-pool-size:14}") int mainPoolSize,
                       ObjectProvider<BaobabMetrics> metrics, ObjectProvider<BaobabExceptionLogger> exceptionLogger) {
        this(backgroundLimit, withHooksLimit(parseLimits(limits), mainPoolSize), metrics.getIfAvailable(), exceptionLogger);
    }

    private static Map<String, Integer> withHooksLimit(Map<String, Integer> limits, int mainPoolSize) {
        Map<String, Integer> merged = new HashMap<>(limits);
        merged.putIfAbsent("hooks", hooksLimitFor(mainPoolSize));
        return merged;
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

    /** Work that has started or waits for a place: its result, and a way to stop it. */
    static final class Running<T> {
        final CompletableFuture<T> result = new CompletableFuture<>();
        /** Counted down when the work's thread has finished, which can be after {@link #result} was cancelled. */
        final java.util.concurrent.CountDownLatch ended = new java.util.concurrent.CountDownLatch(1);
        volatile Future<?> thread;
        final AtomicBoolean timedOut = new AtomicBoolean();
        String name;
        BaobabExecution context;
        Consumer<BaobabException> onFailure;
        /** For work nobody waits for: its time limit, counted from when it starts rather than from when it queued. */
        Duration limitOnStart;

        void cancel() {
            result.cancel(false);
            Future<?> started = thread;
            if (started != null) started.cancel(true);
        }
    }

    /** Work waiting for a place in its name's lane. */
    private record Pending(String workspace, long queuedAt, Running<?> running, Runnable body, Runnable finished) {}

    /**
     * The places of one name ({@code hooks}: 20) and the work waiting for them, in one queue per workspace. A free
     * place goes to the workspaces in turn, so one workspace's burst never holds up another's work.
     */
    private final class Lane {
        private final String name;
        private final int limit;
        private int running;
        private int waiting;
        private final LinkedHashMap<String, ArrayDeque<Pending>> queues = new LinkedHashMap<>();

        Lane(String name, int limit) {
            this.name = name;
            this.limit = limit;
        }

        void admit(Pending pending) {
            synchronized (this) {
                if (running >= limit) {
                    queues.computeIfAbsent(pending.workspace(), ignored -> new ArrayDeque<>()).add(pending);
                    waiting++;
                    return;
                }
                running++;
            }
            launch(pending, this);
        }

        /** A place is free: the next workspace in turn gets it. */
        void finished() {
            Pending next;
            synchronized (this) {
                next = poll();
                if (next == null) running--;
            }
            if (next != null) launch(next, this);
        }

        private Pending poll() {
            while (!queues.isEmpty()) {
                var turn = queues.entrySet().iterator();
                var first = turn.next();
                turn.remove();
                Pending pending = first.getValue().poll();
                waiting--;
                if (!first.getValue().isEmpty()) queues.put(first.getKey(), first.getValue());
                if (pending.running().result.isDone()) {
                    // Stopped while it waited: its time limit passed. It never ran; give back its place.
                    if (pending.finished() != null) pending.finished().run();
                    continue;
                }
                record("baobab.async.wait", name, "waited", pending.queuedAt());
                return pending;
            }
            return null;
        }

        /** How long the work waiting longest has waited, in milliseconds; 0 when nothing waits. */
        synchronized long longestWaitMillis() {
            long now = System.nanoTime(), oldest = now;
            for (ArrayDeque<Pending> queue : queues.values()) {
                Pending head = queue.peek();
                if (head != null && head.queuedAt() < oldest) oldest = head.queuedAt();
            }
            return (now - oldest) / 1_000_000L;
        }

        synchronized int waiting() {
            return waiting;
        }
    }

    /**
     * Starts {@code work} on its own virtual thread in {@code context}. With a limit for its name, it waits for a
     * place there first, in its workspace's queue; {@code extra} (an {@code each}'s own limit) is waited for on the
     * thread. {@code onFailure} runs in the context when the work throws, or is stopped for its time limit while it
     * runs or waits.
     */
    <T> Running<T> start(String name, BaobabExecution context, Task<T> work, Semaphore extra,
                         Consumer<BaobabException> onFailure, Runnable finished) {
        return start(name, context, work, extra, onFailure, finished, null);
    }

    /**
     * As above, for background work: {@code limitOnStart} is its time limit counted from when it starts, so work that
     * queued behind others for a while is not stopped before it runs.
     */
    <T> Running<T> start(String name, BaobabExecution context, Task<T> work, Semaphore extra,
                         Consumer<BaobabException> onFailure, Runnable finished, Duration limitOnStart) {
        Running<T> running = new Running<>();
        running.limitOnStart = limitOnStart;
        running.name = name;
        running.context = context;
        running.onFailure = onFailure;
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        Lane lane = lane(name);
        Runnable body = () -> {
            Thread.currentThread().setName("baobab-async-" + name);
            if (mdc != null) MDC.setContextMap(mdc);
            long started = System.nanoTime();
            String outcome = "ok";
            boolean extraHeld = false;
            try {
                if (extra != null) { extra.acquire(); extraHeld = true; }
                if (running.result.isDone()) return;
                T value = context.call(work::call);
                running.result.complete(value);
            } catch (Throwable thrown) {
                BaobabException failure = running.timedOut.get() ? timedOut(name, null, thrown) : failure(name, thrown);
                outcome = running.timedOut.get() ? "timed_out" : "failed";
                running.result.completeExceptionally(failure);
                fail(running, failure);
            } finally {
                if (extraHeld) extra.release();
                record("baobab.async", name, outcome, started);
                MDC.clear();
                if (lane != null) lane.finished();
                if (finished != null) finished.run();
                running.ended.countDown();
            }
        };
        Pending pending = new Pending(workspaceOf(context), System.nanoTime(), running, body, finished);
        if (lane == null) launch(pending, null);
        else lane.admit(pending);
        return running;
    }

    private void launch(Pending pending, Lane lane) {
        try {
            pending.running().thread = threads.submit(pending.body());
            if (pending.running().limitOnStart != null) stopAfter(pending.running(), pending.running().limitOnStart);
        } catch (RuntimeException refused) {
            BaobabAsyncException stopping = new BaobabAsyncException(Reason.BUSY, pending.running().name,
                    pending.running().name + " could not start: the server is stopping.", refused);
            pending.running().result.completeExceptionally(stopping);
            pending.running().ended.countDown();
            if (lane != null) lane.finished();
            if (pending.finished() != null) pending.finished().run();
        }
    }

    private void fail(Running<?> running, BaobabException failure) {
        if (running.onFailure == null) return;
        try {
            running.context.run(() -> running.onFailure.accept(failure));
        } catch (RuntimeException reporting) {
            log.warn("Could not report the failure of {}: {}", running.name, reporting.getMessage());
        }
    }

    private static String workspaceOf(BaobabExecution context) {
        return context == null || context.tenant() == null || context.tenant().tenantId() == null ? "" : context.tenant().tenantId();
    }

    /**
     * True when new background work of {@code name} should not join the queue: the server already has
     * {@code baobab.async.background-limit} background tasks, or work of that name has waited longer than
     * {@code baobab.async.queue-wait-seconds}. What happens then is the run's {@code whenFull} choice.
     */
    public boolean full(String name) {
        if (background.availablePermits() == 0) return true;
        Lane lane = lane(name);
        return lane != null && lane.longestWaitMillis() > queueWait.toMillis();
    }

    /** Waits until {@code name} has room, at most {@code limit}; false when it still has none. */
    boolean awaitRoom(String name, Duration limit) {
        long until = System.nanoTime() + limit.toNanos();
        while (full(name)) {
            if (System.nanoTime() > until) return false;
            try {
                Thread.sleep(50);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** How many of {@code name} wait for a place now. */
    public int waiting(String name) {
        Lane lane = lane(name);
        return lane == null ? 0 : lane.waiting();
    }

    /**
     * Counts what happened to work that found the server full (waited, ran on the caller's thread, refused, moved
     * to background jobs). Logged once a minute for each name, never once per task.
     */
    public void notice(String name, String what) {
        notices.computeIfAbsent(name + "\u0000" + what, ignored -> new LongAdder()).increment();
        count(name, what.replace(' ', '_').replace("'", ""));
    }

    private void flushNotices() {
        for (var entry : notices.entrySet()) {
            long count = entry.getValue().sumThenReset();
            if (count == 0) continue;
            String[] parts = entry.getKey().split("\u0000", 2);
            log.warn("{}: {} {} in the last minute because the server was full. Raise baobab.async.background-limit or "
                    + "the name's limit in baobab.async.limits, or make the work a background job.", parts[0], count, parts[1]);
        }
    }

    /** The job manager, for {@code job(...)}: runs a job's method in memory, or queues it when the server is full. */
    com.baobab.core.job.JobManager jobs() {
        com.baobab.core.job.JobManager manager = jobs == null ? null : jobs.getIfAvailable();
        if (manager == null) {
            throw new com.baobab.core.exception.BaobabConfigurationException("Baobab.async().job(...) needs background jobs, which are not set up here.");
        }
        return manager;
    }

    @Autowired(required = false)
    void setJobs(ObjectProvider<com.baobab.core.job.JobManager> jobs) {
        this.jobs = jobs;
    }

    @Autowired(required = false)
    void setQueueWait(@Value("${baobab.async.queue-wait-seconds:30}") int seconds) {
        this.queueWait = Duration.ofSeconds(Math.max(1, Math.min(3600, seconds)));
    }

    /** For tests: how long work may wait before new work of its name finds the server full. */
    public void queueWait(Duration wait) {
        this.queueWait = wait;
    }

    /** Stops {@code running} after {@code limit}, marking it timed out; the timer is dropped when it ends first. */
    void stopAfter(Running<?> running, Duration limit) {
        var stop = timer.schedule(() -> {
            if (!running.result.isDone()) {
                running.timedOut.set(true);
                Future<?> thread = running.thread;
                if (thread != null) {
                    thread.cancel(true);
                } else {
                    // Still waiting for a place: it never runs. Say so, as for work stopped while it ran.
                    BaobabAsyncException late = timedOut(running.name, limit, null);
                    if (running.result.completeExceptionally(late)) fail(running, late);
                }
            }
        }, limit.toMillis(), TimeUnit.MILLISECONDS);
        running.result.whenComplete((value, failure) -> stop.cancel(false));
    }

    /** Takes a place for one background task, or refuses when the server already has its limit. */
    void takeBackgroundPlace(String name) {
        if (!background.tryAcquire()) {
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

    public static String words(Duration limit) {
        if (limit.toMillis() < 1000) return limit.toMillis() + " ms";
        if (limit.toSeconds() < 120) return limit.toSeconds() + " seconds";
        return limit.toMinutes() + " minutes";
    }

    private Lane lane(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        Integer limit = limits.get(key);
        if (limit == null || limit <= 0) return null;
        return lanes.computeIfAbsent(key, ignored -> new Lane(key, limit));
    }

    private void record(String metric, String name, String outcome, long started) {
        if (metrics == null) return;
        try {
            metrics.recordTimer(metric, (System.nanoTime() - started) / 1_000_000L, Map.of("name", name, "outcome", outcome));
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

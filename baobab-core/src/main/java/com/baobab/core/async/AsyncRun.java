package com.baobab.core.async;

import com.baobab.core.async.BaobabAsync.Running;
import com.baobab.core.async.BaobabAsync.Step;
import com.baobab.core.async.BaobabAsync.Task;
import com.baobab.core.async.BaobabAsync.Work;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.exception.BaobabAsyncException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.CommittedEffects;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Work to run on virtual threads, as the person who started it. Settings come first, then one way to run:
 *
 * <pre>{@code
 * // several waits at once; the first failure or the time limit stops the rest
 * try (var group = Baobab.async().within(Duration.ofSeconds(3)).group()) {
 *     var balance = group.fork(() -> bank.balance(account));
 *     var kyc = group.fork(() -> kyc.status(customerId));
 *     group.join();
 *     return new Overview(balance.get(), kyc.get());
 * }
 *
 * // many items, a few at a time, each with its own outcome
 * List<Outcome<Receipt>> sent = Baobab.async().name("sms.reminders").limit(20).each(phones, phone -> sms.send(phone, text));
 *
 * // one call with a limit and a fallback
 * Rate rate = Baobab.async().within(Duration.ofMillis(800)).call(() -> fx.rate("USD", "ZWG")).orElse(lastKnownRate);
 *
 * // without waiting, once the save is committed; a failure goes to the Exception Log
 * Baobab.async().name("crm.push").afterCommit(() -> crm.push(invoice.name()));
 * }</pre>
 *
 * Immutable: each setting returns a new run.
 */
public final class AsyncRun {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,59}");

    private final BaobabAsync engine;
    private final String name;
    private final Duration within;
    private final int limit;
    private final WhenFull whenFull;

    /**
     * What {@code background} and {@code afterCommit} do when the server is full: it already has
     * {@code baobab.async.background-limit} background tasks, or work of this name has waited longer than
     * {@code baobab.async.queue-wait-seconds}. Work that must not be lost is a {@link #job} instead.
     */
    public enum WhenFull {
        /** Throw {@code BaobabAsyncException} ({@code BUSY}); {@code afterCommit} puts it in the Exception Log. The default. */
        REFUSE,
        /** Run it now on the caller's thread: never lost, but the caller waits for it. */
        RUN_HERE,
        /** Wait for room, at most the time limit, then refuse. */
        WAIT
    }

    AsyncRun(BaobabAsync engine, String name, Duration within, int limit) {
        this(engine, name, within, limit, WhenFull.REFUSE);
    }

    private AsyncRun(BaobabAsync engine, String name, Duration within, int limit, WhenFull whenFull) {
        this.engine = engine;
        this.name = name;
        this.within = within;
        this.limit = limit;
        this.whenFull = whenFull;
    }

    /**
     * What the work is, such as {@code crm.push}: it names the threads, the metrics and Exception Log entries, and
     * {@code baobab.async.limits} can cap how many of that name run at once on the server.
     */
    public AsyncRun name(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new BaobabValidationException("An async name is up to 60 letters, digits, dots, dashes or underscores, such as crm.push.");
        }
        return new AsyncRun(engine, name, within, limit, whenFull);
    }

    /** What {@code background} and {@code afterCommit} do when the server is full; {@link WhenFull#REFUSE} when not given. */
    public AsyncRun whenFull(WhenFull choice) {
        return new AsyncRun(engine, name, within, limit, Objects.requireNonNull(choice, "choice"));
    }

    /** The time limit, from 1 ms to an hour; 30 seconds when not given. Work still running then is stopped. */
    public AsyncRun within(Duration limit) {
        Objects.requireNonNull(limit, "limit");
        if (limit.isNegative() || limit.isZero() || limit.compareTo(BaobabAsync.LONGEST) > 0) {
            throw new BaobabValidationException("An async time limit is more than zero and at most an hour; longer work is a background job.");
        }
        return new AsyncRun(engine, name, limit, this.limit, whenFull);
    }

    /** How many tasks of this group or {@code each} run at the same time, 1 to 100; 10 for {@code each} when not given. */
    public AsyncRun limit(int atOnce) {
        if (atOnce < 1 || atOnce > BaobabAsync.MOST_AT_ONCE) {
            throw new BaobabValidationException("An async limit is from 1 to " + BaobabAsync.MOST_AT_ONCE + ".");
        }
        return new AsyncRun(engine, name, within, atOnce, whenFull);
    }

    /** Several pieces of work at once, joined together: see {@link AsyncGroup}. */
    public AsyncGroup group() {
        return new AsyncGroup(engine, name, within, limit == 0 ? null : new Semaphore(limit, true));
    }

    /** Runs {@code work} and waits for it, at most the time limit. Never throws; the outcome holds the value or why not. */
    public <T> Outcome<T> call(Task<T> work) {
        Objects.requireNonNull(work, "work");
        Running<T> running = engine.start(name, BaobabExecution.capture(), work, null, null, null);
        return await(running, within);
    }

    /**
     * Runs {@code work} on every item, {@code limit} at a time (10 when not given), and waits for all of them, at most
     * the time limit in total. One outcome per item, in the items' order; a failure doesn't stop the others. At most
     * 10,000 items.
     */
    public <I, T> List<Outcome<T>> each(Collection<? extends I> items, Step<? super I, ? extends T> work) {
        Objects.requireNonNull(work, "work");
        checkItems(items);
        BaobabExecution context = BaobabExecution.capture();
        Semaphore atOnce = new Semaphore(limit == 0 ? 10 : limit, true);
        List<Running<T>> started = new ArrayList<>(items.size());
        try {
            for (I item : items) {
                started.add(engine.start(name, context, () -> work.apply(item), atOnce, null, null));
            }
        } catch (RuntimeException refused) {
            started.forEach(Running::cancel);
            throw refused;
        }
        long deadline = System.nanoTime() + within.toNanos();
        List<Outcome<T>> outcomes = new ArrayList<>(started.size());
        for (Running<T> running : started) {
            long left = deadline - System.nanoTime();
            outcomes.add(await(running, Duration.ofNanos(Math.max(1, left))));
        }
        return outcomes;
    }

    /**
     * As {@link #each}, but all or nothing: the values in the items' order, or the first failure thrown, which also
     * stops the items still running.
     */
    public <I, T> List<T> eachOrFail(Collection<? extends I> items, Step<? super I, ? extends T> work) {
        Objects.requireNonNull(work, "work");
        checkItems(items);
        try (AsyncGroup group = new AsyncGroup(engine, name, within, new Semaphore(limit == 0 ? 10 : limit, true))) {
            List<AsyncGroup.Fork<T>> forks = new ArrayList<>(items.size());
            for (I item : items) forks.add(group.fork(() -> work.apply(item)));
            group.join();
            List<T> values = new ArrayList<>(forks.size());
            for (AsyncGroup.Fork<T> fork : forks) values.add(fork.get());
            return values;
        }
    }

    /**
     * Starts {@code work} now without waiting for it. It is not kept: a restart loses it, so work that must happen is
     * a background job. A failure, or running past the time limit, goes to the Exception Log. Refused with
     * {@link BaobabAsyncException} ({@code BUSY}) when the server already has {@code baobab.async.background-limit}
     * background tasks.
     */
    public void background(Work work) {
        Objects.requireNonNull(work, "work");
        startBackground(BaobabExecution.capture(), work);
    }

    /**
     * As {@link #background}, once the current transaction commits; never after a rollback. Without a transaction it
     * starts now. The save is already done when it starts, so a full server puts the refusal in the Exception Log
     * instead of failing the save.
     */
    public void afterCommit(Work work) {
        Objects.requireNonNull(work, "work");
        BaobabExecution context = BaobabExecution.capture();
        CommittedEffects.run(() -> {
            try {
                startBackground(context, work);
            } catch (BaobabAsyncException refused) {
                context.run(() -> engine.report(name, refused));
            }
        });
    }

    /**
     * Runs a background job's method ({@code @BaobabJob}, taking nothing or a {@code Map}) in memory, as a job runs:
     * as the system in the current workspace. When the server is full, or the method takes a {@code JobContext}, it is
     * queued as a real background job instead, stored and kept across restarts, so it is never lost; it may then run
     * later. Inside a transaction it starts once the transaction commits.
     *
     * <pre>{@code
     * Baobab.async().job("crmSync", "push", Map.of("invoice", invoice.getName()));
     * }</pre>
     */
    public void job(String bean, String method, java.util.Map<String, Object> args) {
        com.baobab.core.job.JobManager jobs = engine.jobs();
        Runnable inMemory = jobs.inMemory(bean, method, args);
        String workspace = com.baobab.core.security.TenantContext.requireTenantId();
        String jobName = "async".equals(name) ? bean + "." + method : name;
        BaobabExecution context = BaobabExecution.capture();
        CommittedEffects.run(() -> {
            if (inMemory == null || engine.full(jobName)) {
                engine.notice(jobName, "moved to background jobs");
                context.run(() -> jobs.enqueue(bean, method, args));
                return;
            }
            try {
                engine.takeBackgroundPlace(jobName);
            } catch (BaobabAsyncException busy) {
                engine.notice(jobName, "moved to background jobs");
                context.run(() -> jobs.enqueue(bean, method, args));
                return;
            }
            Running<Void> running = engine.start(jobName, context, () -> {
                com.baobab.core.security.TenantContext.runAs(com.baobab.core.security.TenantContext.system(workspace), inMemory);
                return null;
            }, null, failure -> engine.report(jobName, failure), engine::releaseBackgroundPlace);
            engine.stopAfter(running, within);
        });
    }

    private void startBackground(BaobabExecution context, Work work) {
        if (engine.full(name)) {
            switch (whenFull) {
                case RUN_HERE -> {
                    engine.notice(name, "ran on the caller's thread");
                    runHere(context, work);
                    return;
                }
                case WAIT -> {
                    if (!engine.awaitRoom(name, within)) {
                        engine.notice(name, "refused");
                        throw new BaobabAsyncException(BaobabAsyncException.Reason.BUSY, name, name
                                + " was not started: the server stayed full for " + BaobabAsync.words(within) + ".");
                    }
                    engine.notice(name, "waited for room");
                }
                case REFUSE -> {
                    engine.notice(name, "refused");
                    throw new BaobabAsyncException(BaobabAsyncException.Reason.BUSY, name, name
                            + " was not started: the server is full (baobab.async.background-limit, baobab.async.queue-wait-seconds).");
                }
            }
        }
        try {
            engine.takeBackgroundPlace(name);
        } catch (BaobabAsyncException busy) {
            if (whenFull != WhenFull.RUN_HERE) throw busy;
            engine.notice(name, "ran on the caller's thread");
            runHere(context, work);
            return;
        }
        Running<Void> running = engine.start(name, context, () -> {
            work.run();
            return null;
        }, null, failure -> engine.report(name, failure), engine::releaseBackgroundPlace);
        engine.stopAfter(running, within);
    }

    /** Runs the work now on the caller's thread; a failure goes to the Exception Log, as it would in the background. */
    private void runHere(BaobabExecution context, Work work) {
        context.run(() -> {
            try {
                work.run();
            } catch (Exception failed) {
                if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
                engine.report(name, BaobabAsync.failure(name, failed));
            }
        });
    }

    private <T> Outcome<T> await(Running<T> running, Duration limit) {
        try {
            return Outcome.ok(running.result.get(limit.toNanos(), TimeUnit.NANOSECONDS));
        } catch (TimeoutException late) {
            running.cancel();
            return Outcome.failed(BaobabAsync.timedOut(name, within, null));
        } catch (CancellationException stopped) {
            return Outcome.failed(BaobabAsync.timedOut(name, within, null));
        } catch (ExecutionException failed) {
            return Outcome.failed(BaobabAsync.failure(name, failed.getCause()));
        } catch (InterruptedException interrupted) {
            running.cancel();
            Thread.currentThread().interrupt();
            return Outcome.failed(BaobabAsync.failure(name, interrupted));
        }
    }

    private static void checkItems(Collection<?> items) {
        Objects.requireNonNull(items, "items");
        if (items.size() > BaobabAsync.MOST_ITEMS) {
            throw new BaobabValidationException("Async work takes at most " + BaobabAsync.MOST_ITEMS
                    + " items at once; page through larger sets, or use a background job.");
        }
    }
}

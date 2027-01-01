package com.baobab.core.async;

import com.baobab.core.async.BaobabAsync.Running;
import com.baobab.core.async.BaobabAsync.Task;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabValidationException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;

/**
 * Several pieces of work at once, all or nothing. {@link #fork} starts each; {@link #join} waits for all of them, and
 * the first failure or the time limit stops the rest and is thrown. Closing the group stops whatever still runs and
 * waits up to five seconds for it to end:
 *
 * <pre>{@code
 * try (var group = Baobab.async().within(Duration.ofSeconds(3)).group()) {
 *     var balance = group.fork(() -> bank.balance(account));
 *     var limits = group.fork(() -> Baobab.query("Limit").where("account", EQ, account).rows());
 *     group.join();
 *     show(balance.get(), limits.get());
 * }
 * }</pre>
 *
 * Stopping is a request: Java interrupts the work, and work that waits on I/O or checks interruption ends at once.
 * Work that ignores interruption (a busy loop, a call with no time limit of its own) keeps running; closing then logs
 * which forks did not end and returns, and their places stay taken until they do. Give outside calls their own time
 * limits. Forks do not share the caller's database transaction.
 *
 * The shape follows Java's structured concurrency, which is still a preview in Java 25. Not for use by several threads.
 */
public final class AsyncGroup implements AutoCloseable {
    private final BaobabAsync engine;
    private final String name;
    private final Duration within;
    private final Semaphore atOnce;
    private final BaobabExecution context = BaobabExecution.capture();
    private final List<Running<?>> forks = new ArrayList<>();
    private final BlockingQueue<Running<?>> finished = new LinkedBlockingQueue<>();
    private boolean joined;

    AsyncGroup(BaobabAsync engine, String name, Duration within, Semaphore atOnce) {
        this.engine = engine;
        this.name = name;
        this.within = within;
        this.atOnce = atOnce;
    }

    /** One piece of the group's work; its value is there after {@link AsyncGroup#join()}. */
    public static final class Fork<T> {
        private final Running<T> running;

        private Fork(Running<T> running) {
            this.running = running;
        }

        /** The value, once the group has joined. */
        public T get() {
            if (!running.result.isDone() || running.result.isCompletedExceptionally()) {
                throw new IllegalStateException("A fork's value is there once the group has joined without a failure.");
            }
            return running.result.join();
        }
    }

    /** Starts {@code work} now, as the person who made the group. At most 10,000 forks. */
    public <T> Fork<T> fork(Task<T> work) {
        Objects.requireNonNull(work, "work");
        if (joined) throw new IllegalStateException("This group has joined; make a new one for more work.");
        if (forks.size() >= BaobabAsync.MOST_ITEMS) {
            throw new BaobabValidationException("An async group forks at most " + BaobabAsync.MOST_ITEMS + " tasks.");
        }
        Running<T> running = engine.start(name, context, work, atOnce, null, null);
        forks.add(running);
        running.result.whenComplete((value, failure) -> finished.add(running));
        return new Fork<>(running);
    }

    /**
     * Waits for every fork, at most the time limit from now. Throws the first failure (a Baobab exception the work
     * threw, as it is), or {@code BaobabAsyncException} for the time limit, after stopping the forks still running.
     */
    public void join() {
        if (joined) return;
        joined = true;
        long deadline = System.nanoTime() + within.toNanos();
        int waiting = forks.size();
        try {
            while (waiting > 0) {
                long left = deadline - System.nanoTime();
                Running<?> done = left <= 0 ? null : finished.poll(left, TimeUnit.NANOSECONDS);
                if (done == null) {
                    stopAll();
                    throw BaobabAsync.timedOut(name, within, null);
                }
                waiting--;
                if (done.result.isCompletedExceptionally()) {
                    stopAll();
                    throw failureOf(done);
                }
            }
        } catch (InterruptedException interrupted) {
            stopAll();
            Thread.currentThread().interrupt();
            throw BaobabAsync.failure(name, interrupted);
        }
    }

    /** How long closing waits for stopped forks to end. */
    static final Duration CLOSE_WAIT = Duration.ofSeconds(5);

    /** Stops whatever still runs and waits, up to {@link #CLOSE_WAIT}, for the forks that started to end. */
    @Override
    public void close() {
        stopAll();
        long deadline = System.nanoTime() + CLOSE_WAIT.toNanos();
        int still = 0;
        boolean interrupted = false;
        for (Running<?> running : forks) {
            if (running.thread == null) continue; // never started: it returns at once if it ever does
            try {
                long left = deadline - System.nanoTime();
                if (left <= 0 || !running.ended.await(left, TimeUnit.NANOSECONDS)) still++;
            } catch (InterruptedException stop) {
                interrupted = true;
                still++;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (still > 0) {
            LoggerFactory.getLogger(AsyncGroup.class).warn(
                    "{}: {} fork(s) did not end within {} s of being stopped; they ignore interruption and still hold their places.",
                    name, still, CLOSE_WAIT.toSeconds());
        }
    }

    private void stopAll() {
        for (Running<?> running : forks) {
            if (!running.result.isDone()) running.cancel();
        }
    }

    private BaobabException failureOf(Running<?> done) {
        try {
            done.result.join();
            return BaobabAsync.failure(name, new IllegalStateException("no failure"));
        } catch (CompletionException failed) {
            return BaobabAsync.failure(name, failed.getCause());
        } catch (CancellationException stopped) {
            return BaobabAsync.timedOut(name, within, null);
        }
    }
}

package com.baobab.core.coalesce;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;

/**
 * One named piece of work to coalesce. {@link #run(Runnable)} starts it at once when no run is in its window on any
 * server; otherwise it only marks that the work is wanted again, and the server running it runs it once more when the
 * window ends. The work should read the current state rather than rely on what the call passed, because folded calls
 * are not replayed one by one.
 */
@Slf4j
public final class Coalesce {
    static final Duration DEFAULT_WINDOW = Duration.ofSeconds(5);
    private static final Duration SHORTEST = Duration.ofMillis(100);
    private static final Duration LONGEST = Duration.ofHours(1);
    private static final Duration WANTED_KEPT = Duration.ofHours(1);
    private static final String KIND = "coalesce";

    private final BaobabCoalescing owner;
    private final BaobabSharedStore store;
    private final String name;
    private final Duration window;
    private final String fixedScope;

    Coalesce(BaobabCoalescing owner, BaobabSharedStore store, String name, Duration window, String fixedScope) {
        this.owner = owner;
        this.store = store;
        this.name = name;
        this.window = window;
        this.fixedScope = fixedScope;
    }

    /** At most one run per this much time (default 5 seconds; 100 milliseconds to 1 hour). */
    public Coalesce atMostEvery(Duration window) {
        if (window == null || window.compareTo(SHORTEST) < 0 || window.compareTo(LONGEST) > 0) {
            throw new BaobabValidationException("A coalesce window is between 100 milliseconds and 1 hour.");
        }
        return new Coalesce(owner, store, name, window, fixedScope);
    }

    /** One window for the whole site rather than one per workspace. */
    public Coalesce siteWide() {
        return new Coalesce(owner, store, name, window, SharedKeys.SITE);
    }

    /**
     * Runs the work now on a background thread, in the caller's workspace and as the caller, or folds this call into
     * the run already in its window. Returns at once: {@code true} when this call started a run.
     */
    public boolean run(Runnable work) {
        if (work == null) throw new BaobabValidationException("Coalesced work is required.");
        Optional<TenantExecution> caller = TenantContext.current();
        String scope = fixedScope != null ? fixedScope : caller.map(TenantExecution::tenantId).orElse(SharedKeys.SITE);
        String slot = SharedKeys.of(scope, KIND, name, "slot");
        String wanted = SharedKeys.of(scope, KIND, name, "wanted");
        String token = UUID.randomUUID().toString();
        try {
            if (!store.setIfAbsent(slot, token, window)) {
                store.set(wanted, "1", WANTED_KEPT.plus(window.multipliedBy(3)));
                // The run may have ended between the two calls: if its slot is free now, this call runs it.
                if (!store.setIfAbsent(slot, token, window)) return false;
            }
        } catch (RuntimeException unavailable) {
            log.warn("Coalesce {} could not reach the shared store, so the work runs now; failureType={}", name,
                    unavailable.getClass().getSimpleName());
            start(caller, work, null, null, null);
            return true;
        }
        start(caller, work, slot, wanted, token);
        return true;
    }

    private void start(Optional<TenantExecution> caller, Runnable work, String slot, String wanted, String token) {
        Thread thread = Thread.ofVirtual().name("coalesce-" + name).unstarted(() -> {
            try {
                if (slot == null) runOnce(caller, work);
                else loop(caller, work, slot, wanted, token);
            } finally {
                owner.running.remove(Thread.currentThread());
            }
        });
        owner.running.add(thread);
        thread.start();
    }

    private void loop(Optional<TenantExecution> caller, Runnable work, String slot, String wanted, String token) {
        try {
            while (true) {
                store.delete(wanted);
                long started = System.nanoTime();
                Thread keeper = keepSlot(slot, token);
                try {
                    runOnce(caller, work);
                } finally {
                    keeper.interrupt();
                }
                long left = window.toNanos() - (System.nanoTime() - started);
                if (left > 0) Thread.sleep(Duration.ofNanos(left));
                store.deleteIfEquals(slot, token);
                // A call that marked the work after the slot was let go runs it itself; one before is seen here.
                if (store.get(wanted) == null || !store.setIfAbsent(slot, token, window)) return;
            }
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException unavailable) {
            log.warn("Coalesce {} lost the shared store between runs; failureType={}", name, unavailable.getClass().getSimpleName());
        }
    }

    /** Keeps the slot while a run lasts longer than its window, so no other server starts a second run beside it. */
    private Thread keepSlot(String slot, String token) {
        return Thread.ofVirtual().start(() -> {
            try {
                while (true) {
                    Thread.sleep(window.dividedBy(2));
                    store.expireIfEquals(slot, token, window);
                }
            } catch (InterruptedException done) {
                // the run finished
            } catch (RuntimeException unavailable) {
                // the slot lapses on its own
            }
        });
    }

    private void runOnce(Optional<TenantExecution> caller, Runnable work) {
        try {
            if (caller.isPresent()) TenantContext.runAs(caller.get(), work);
            else work.run();
        } catch (RuntimeException failed) {
            log.error("Coalesced work {} failed; failureType={}", name, failed.getClass().getSimpleName(), failed);
        }
    }
}

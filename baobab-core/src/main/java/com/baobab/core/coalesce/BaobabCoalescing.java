package com.baobab.core.coalesce;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Folds a burst of the same work into as few runs as possible, across every server: at most one run per window, and
 * one more at the window's end if anything asked again meanwhile, so the last change is never missed. Reached through
 * {@code Baobab.coalesce(name)}.
 *
 * <pre>{@code
 * // 5,000 rows imported: the search index for Invoice is rebuilt twice, not 5,000 times
 * Baobab.coalesce("search.reindex." + type).atMostEvery(Duration.ofSeconds(10)).run(() -> reindex(type));
 *
 * // Work that must happen even if this server stops: queue it, once per window
 * Baobab.coalesce("statements.refresh").run(() -> jobManager.enqueue("statements", "refresh", Map.of()));
 * }</pre>
 */
public final class BaobabCoalescing implements AutoCloseable {
    private final BaobabSharedStore store;
    final Set<Thread> running = ConcurrentHashMap.newKeySet();

    public BaobabCoalescing(BaobabSharedStore store) {
        this.store = store;
    }

    /** The work with this name (letters, digits, {@code . _ -}); kept per workspace unless {@link Coalesce#siteWide()}. */
    public Coalesce named(String name) {
        return new Coalesce(this, store, SharedKeys.checked(name, "coalesce name"), Coalesce.DEFAULT_WINDOW, null);
    }

    /** Stops the runs in progress on this server; for shutdown. */
    @Override
    public void close() {
        running.forEach(Thread::interrupt);
    }
}

package com.baobab.core.progress;

import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.shared.BaobabSharedStore;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.util.Optional;

/**
 * Live progress of long work, shared by every server. Reached through {@code Baobab.progress(key)}.
 *
 * <pre>{@code
 * BaobabProgress progress = Baobab.progress("loan-import:" + batchId).start(rows.size(), "Checking loans");
 * for (Row row : rows) { check(row); progress.add(1); }
 * progress.finish("All " + rows.size() + " loans checked");
 * }</pre>
 *
 * The person who started it gets each update on {@code /user/queue/progress}; anyone may read it again with
 * {@code GET /api/progress/{key}} only if it is theirs. It is kept a day after its last update.
 */
public final class BaobabProgressTracker {
    private final BaobabSharedStore store;
    private final @Nullable RealtimeService realtime;
    private final Clock clock;

    public BaobabProgressTracker(BaobabSharedStore store, @Nullable RealtimeService realtime) {
        this(store, realtime, Clock.systemUTC());
    }

    public BaobabProgressTracker(BaobabSharedStore store, @Nullable RealtimeService realtime, Clock clock) {
        this.store = store;
        this.realtime = realtime;
        this.clock = clock;
    }

    /** The progress of the work with this key in the current workspace; keys are yours to choose, such as "import:42". */
    public BaobabProgress of(String key) {
        return new BaobabProgress(store, realtime, clock, key);
    }

    /** Where the work with this key stands, from any server; empty when it is unknown or over a day old. */
    public Optional<ProgressState> read(String key) {
        if (!BaobabProgress.validKey(key)) return Optional.empty();
        return BaobabProgress.read(store, BaobabProgress.storedKey(key));
    }
}

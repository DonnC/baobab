package com.baobab.core.ranking;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;

/**
 * Top lists every server shares: the most-opened projects, the busiest queues, the people who closed the most tasks.
 * Each add is one step in Redis, so a ranking stays cheap however often it changes. Reached through
 * {@code Baobab.rankings(name)}.
 *
 * <pre>{@code
 * Baobab.rankings("task.most-opened").add(projectName);              // +1
 * Baobab.rankings("task.closed-by").add(user, 3);                     // +3
 * List<Ranked> top = Baobab.rankings("task.most-opened").top(10);     // highest first
 * }</pre>
 */
public final class BaobabRankings {
    private final BaobabSharedStore store;

    public BaobabRankings(BaobabSharedStore store) {
        this.store = store;
    }

    /** The ranking with this name (letters, digits, {@code . _ -}); kept per workspace unless {@link Ranking#siteWide()}. */
    public Ranking named(String name) {
        return new Ranking(store, SharedKeys.checked(name, "ranking name"), Ranking.DEFAULT_KEEP, Ranking.DEFAULT_KEPT, null);
    }
}

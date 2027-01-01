package com.baobab.core.unique;

import com.baobab.core.Baobab;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import java.time.Clock;
import java.time.ZoneId;
import java.util.function.Supplier;

/**
 * Counts of different things, per day, every server shares: how many different people signed in today, how many
 * different customers a portal served this week. Redis keeps each day in a fixed 12 KB however many members it
 * counts, and estimates the count to within about 0.8%. Reached through {@code Baobab.uniques(name)}.
 *
 * <pre>{@code
 * Baobab.uniques("desk.people").add(userId);
 * long today = Baobab.uniques("desk.people").count();
 * long thisWeek = Baobab.uniques("desk.people").countLastDays(7);   // each person once across the 7 days
 * }</pre>
 */
public final class BaobabUniques {
    private final BaobabSharedStore store;
    private final Clock clock;
    private final Supplier<ZoneId> zone;

    public BaobabUniques(BaobabSharedStore store) {
        this(store, Clock.systemUTC(), BaobabUniques::workspaceZone);
    }

    /** With a set clock and time zone; for tests. */
    public BaobabUniques(BaobabSharedStore store, Clock clock, Supplier<ZoneId> zone) {
        this.store = store;
        this.clock = clock;
        this.zone = zone;
    }

    /** The count with this name (letters, digits, {@code . _ -}); kept per workspace unless {@link Uniques#siteWide()}. */
    public Uniques named(String name) {
        return new Uniques(store, clock, zone, SharedKeys.checked(name, "unique count name"), Uniques.DEFAULT_DAYS, null);
    }

    /** The workspace's time zone from its settings, or the server's outside a running application. */
    private static ZoneId workspaceZone() {
        try {
            return Baobab.settings().regional().timeZone();
        } catch (RuntimeException notRunning) {
            return ZoneId.systemDefault();
        }
    }
}

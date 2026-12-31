package com.baobab.core.counter;

import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedLimits;

import java.time.Duration;

/**
 * Counters shared by every server of the site (Redis), kept apart for each workspace. Reached through
 * {@code Baobab.counters()}.
 *
 * <pre>{@code
 * // Count each customer's quotes today, on all servers together.
 * BaobabCounter quotes = Baobab.counters().named("billing.quotes-today").keptFor(Duration.ofDays(1));
 * long sent = quotes.add(customerId);
 *
 * // Cache something about Loan records until any Loan changes: the key moves on with each committed change.
 * long version = Baobab.counters().recordChanges("Loan");
 * Baobab.cache("loan-summary").get(branch + ":" + version, LoanSummary.class, Duration.ofMinutes(10), () -> summarise(branch));
 * }</pre>
 */
public final class BaobabCounters {
    /** The framework's counter of committed changes per document type; see {@link #recordChanges}. */
    public static final String RECORD_CHANGES = "baobab.record-changes";
    private static final Duration DEFAULT_KEPT = Duration.ofDays(30);

    private final BaobabSharedStore store;
    private final SharedLimits limits;

    public BaobabCounters(BaobabSharedStore store, SharedLimits limits) {
        this.store = store;
        this.limits = limits;
    }

    /** A counter whose keys are kept 30 days from their first add, unless {@code keptFor} says otherwise. */
    public BaobabCounter named(String name) {
        return new BaobabCounter(store, limits, name, DEFAULT_KEPT, null);
    }

    /**
     * A number that moves on each time records of this type are saved or deleted in this workspace, counted after the
     * commit on every server. Put it in a cache key to keep a cached answer exactly until the records change. It can
     * start again from zero after 30 days, so pair it with an expiry rather than relying on it alone.
     */
    public long recordChanges(String documentType) {
        return named(RECORD_CHANGES).get(documentType);
    }

    /** Counts a committed change of this type in this workspace. Baobab does it for its own saves and deletes. */
    public void recordChanged(String documentType) {
        named(RECORD_CHANGES).add(documentType);
    }
}

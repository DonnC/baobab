package com.baobab.core.unique;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * One unique count, kept per day in the workspace's time zone. A day lapses {@link #keepingDays(int)} days after it
 * (90 by default), so {@link #countLastDays(int)} reaches that far back.
 */
public final class Uniques {
    static final int DEFAULT_DAYS = 90;
    /** The most days a count keeps, and so the most one {@link #countLastDays(int)} reaches. */
    public static final int MAX_DAYS = 400;
    private static final int MAX_MEMBER = 200;
    private static final String KIND = "unique";

    private final BaobabSharedStore store;
    private final Clock clock;
    private final Supplier<ZoneId> zone;
    private final String name;
    private final int days;
    private final String fixedScope;

    Uniques(BaobabSharedStore store, Clock clock, Supplier<ZoneId> zone, String name, int days, String fixedScope) {
        this.store = store;
        this.clock = clock;
        this.zone = zone;
        this.name = name;
        this.days = days;
        this.fixedScope = fixedScope;
    }

    /** Keeps each day this many days (1 to 400). */
    public Uniques keepingDays(int count) {
        if (count < 1 || count > MAX_DAYS) throw new BaobabValidationException("A unique count keeps 1 to " + MAX_DAYS + " days.");
        return new Uniques(store, clock, zone, name, count, fixedScope);
    }

    /** One count for the whole site rather than one per workspace. */
    public Uniques siteWide() {
        return new Uniques(store, clock, zone, name, days, SharedKeys.SITE);
    }

    /** Counts a member today; {@code true} if it was not counted today yet. */
    public boolean add(String member) {
        if (member == null || member.isBlank() || member.length() > MAX_MEMBER) {
            throw new BaobabValidationException("A counted member is 1 to " + MAX_MEMBER + " characters.");
        }
        LocalDate today = today();
        return store.uniqueAdd(key(today), member, Duration.ofDays(days + 1L));
    }

    /** How many different members today. */
    public long count() {
        return countOn(today());
    }

    /** How many different members on one day. */
    public long countOn(LocalDate day) {
        return store.uniqueCount(List.of(key(day)));
    }

    /** How many different members over the last {@code count} days, today included, each counted once. */
    public long countLastDays(int count) {
        if (count < 1 || count > days) throw new BaobabValidationException("This count reaches back 1 to " + days + " days.");
        LocalDate today = today();
        List<String> keys = new ArrayList<>(count);
        for (int back = 0; back < count; back++) keys.add(key(today.minusDays(back)));
        return store.uniqueCount(keys);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(zone.get()));
    }

    private String key(LocalDate day) {
        String scope = fixedScope != null ? fixedScope
                : TenantContext.current().map(TenantExecution::tenantId).orElse(SharedKeys.SITE);
        return SharedKeys.of(scope, KIND, name, day.toString());
    }
}

package com.baobab.core.ranking;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.Ranked;
import com.baobab.core.shared.SharedKeys;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One ranking: members with scores, read highest first. It keeps its highest {@link #keeping(int)} members (1,000 by
 * default), dropping the lowest when a new one comes in, and lapses {@link #keptFor(Duration)} after its last change
 * (30 days by default). For a ranking per period, put the period in the name: {@code "task.closed-by.2026-12"}.
 */
public final class Ranking {
    static final int DEFAULT_KEEP = 1_000;
    static final Duration DEFAULT_KEPT = Duration.ofDays(30);
    /** The most members one ranking keeps. */
    public static final int MAX_KEEP = 10_000;
    /** The most members one {@link #top(int)} returns. */
    public static final int MAX_TOP = 1_000;
    private static final int MAX_MEMBER = 200;
    private static final String KIND = "ranking";

    private final BaobabSharedStore store;
    private final String name;
    private final int keep;
    private final Duration kept;
    private final String fixedScope;

    Ranking(BaobabSharedStore store, String name, int keep, Duration kept, String fixedScope) {
        this.store = store;
        this.name = name;
        this.keep = keep;
        this.kept = kept;
        this.fixedScope = fixedScope;
    }

    /** Keeps this many of the highest members (1 to 10,000). */
    public Ranking keeping(int members) {
        if (members < 1 || members > MAX_KEEP) throw new BaobabValidationException("A ranking keeps 1 to " + MAX_KEEP + " members.");
        return new Ranking(store, name, members, kept, fixedScope);
    }

    /** Lapses this long after its last change (1 minute to 400 days). */
    public Ranking keptFor(Duration time) {
        if (time == null || time.compareTo(Duration.ofMinutes(1)) < 0 || time.compareTo(Duration.ofDays(400)) > 0) {
            throw new BaobabValidationException("A ranking is kept for 1 minute to 400 days.");
        }
        return new Ranking(store, name, keep, time, fixedScope);
    }

    /** One ranking for the whole site rather than one per workspace. */
    public Ranking siteWide() {
        return new Ranking(store, name, keep, kept, SharedKeys.SITE);
    }

    /** Adds 1 to a member's score; returns the new score. */
    public double add(String member) {
        return add(member, 1);
    }

    /** Adds to a member's score (a negative amount lowers it); returns the new score. */
    public double add(String member, double amount) {
        if (!Double.isFinite(amount)) throw new BaobabValidationException("A ranking score must be a number.");
        return store.rankAdd(key(), checked(member), amount, keep, kept);
    }

    /** The highest-scored members, highest first (at most 1,000). */
    public List<Ranked> top(int count) {
        if (count < 1) return List.of();
        return store.rankTop(key(), Math.min(count, Math.min(MAX_TOP, keep)));
    }

    /** A member's score, or {@code null} when it is not ranked. */
    public @Nullable Double score(String member) {
        return store.rankScore(key(), checked(member));
    }

    /** Takes a member out; {@code true} if it was ranked. */
    public boolean remove(String member) {
        return store.rankRemove(key(), checked(member));
    }

    private String key() {
        String scope = fixedScope != null ? fixedScope
                : TenantContext.current().map(TenantExecution::tenantId).orElse(SharedKeys.SITE);
        return SharedKeys.of(scope, KIND, name, "members");
    }

    private static String checked(String member) {
        if (member == null || member.isBlank() || member.length() > MAX_MEMBER) {
            throw new BaobabValidationException("A ranked member is 1 to " + MAX_MEMBER + " characters.");
        }
        return member;
    }
}

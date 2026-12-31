package com.baobab.core.cache;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Hits and misses of each shared cache on this server, counted in memory: no extra Redis call per read. Servers share
 * their counts in the server list, which adds them up. At most {@link #MAX_NAMES} caches and {@link #MAX_SCOPES}
 * workspaces per cache are counted; beyond that reads still work, uncounted.
 */
public final class CacheCounts {
    static final int MAX_NAMES = 500;
    static final int MAX_SCOPES = 200;

    private record Counts(LongAdder hits, LongAdder misses, Set<String> scopes) { }

    private final ConcurrentHashMap<String, Counts> counts = new ConcurrentHashMap<>();

    void hit(String name, String scope) {
        Counts found = of(name, scope);
        if (found != null) found.hits().increment();
    }

    void miss(String name, String scope) {
        Counts found = of(name, scope);
        if (found != null) found.misses().increment();
    }

    /** Every counted cache on this server, by name. */
    public List<CacheUse> snapshot() {
        List<CacheUse> uses = new ArrayList<>();
        counts.forEach((name, found) -> uses.add(new CacheUse(name, found.hits().sum(), found.misses().sum(), List.copyOf(found.scopes()))));
        uses.sort(Comparator.comparing(CacheUse::name));
        return uses;
    }

    private Counts of(String name, String scope) {
        Counts found = counts.get(name);
        if (found == null) {
            if (counts.size() >= MAX_NAMES) return null;
            found = counts.computeIfAbsent(name, key -> new Counts(new LongAdder(), new LongAdder(), ConcurrentHashMap.newKeySet()));
        }
        if (found.scopes().size() < MAX_SCOPES) found.scopes().add(scope);
        return found;
    }
}

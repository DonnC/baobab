package com.baobab.core.cache;

import java.util.List;

/**
 * How one shared cache has been used: answers found in it, answers that had to be worked out, and the workspaces it
 * was used in ({@code site} for site-wide entries).
 */
public record CacheUse(String name, long hits, long misses, List<String> scopes) {
    public CacheUse {
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
    }

    /** Hits as a share of all reads, 0 to 100; -1 before the first read. */
    public int hitPercent() {
        long reads = hits + misses;
        return reads == 0 ? -1 : (int) Math.round(hits * 100.0 / reads);
    }
}

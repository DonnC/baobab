package com.baobab.core.service;

import org.jspecify.annotations.Nullable;
import org.springframework.cache.Cache;

/**
 * A record's cached copy carries its version and id, so writes that finish out of order keep the newest copy:
 * <ul>
 *   <li>a copy replaces a cached one only when its version is at least as new;</li>
 *   <li>a deleted or renamed record leaves a marker with its id, so a late write of that record cannot bring it back,
 *       while a new record with the same name (another id) is cached as usual.</li>
 * </ul>
 * The compare and write run under a lock per key, so two commits on one server cannot interleave. Copies on other
 * servers follow their own commits and change hints, as before.
 */
final class CachedCopy {
    private static final String GONE = "x:";
    private static final Object[] LOCKS = new Object[256];

    static {
        for (int i = 0; i < LOCKS.length; i++) LOCKS[i] = new Object();
    }

    private CachedCopy() {
    }

    /** The JSON of a cached copy, or {@code null} for a deleted record's marker. */
    static @Nullable String json(String cached) {
        if (cached.startsWith(GONE)) return null;
        if (!cached.startsWith("v")) return cached; // written before versions were kept
        int start = cached.indexOf('\n');
        return start < 0 ? null : cached.substring(start + 1);
    }

    static void publish(Cache cache, String key, long version, @Nullable String id, String json) {
        synchronized (lock(key)) {
            String current = cache.get(key, String.class);
            if (current != null && !newer(current, version, id)) return;
            cache.put(key, "v" + version + ":" + (id == null ? "" : id) + "\n" + json);
        }
    }

    static void gone(Cache cache, String key, @Nullable String id) {
        synchronized (lock(key)) {
            if (id == null) cache.evict(key);
            else cache.put(key, GONE + id);
        }
    }

    /** Whether a copy of {@code version} of record {@code id} may replace {@code current}. */
    private static boolean newer(String current, long version, @Nullable String id) {
        if (current.startsWith(GONE)) return id == null || !current.substring(GONE.length()).equals(id);
        if (!current.startsWith("v")) return true;
        int colon = current.indexOf(':');
        int end = current.indexOf('\n');
        if (colon < 0 || end < colon) return true;
        String currentId = current.substring(colon + 1, end);
        if (id != null && !currentId.isEmpty() && !currentId.equals(id)) return false; // the name belongs to another live record now
        try {
            return version >= Long.parseLong(current.substring(1, colon));
        } catch (NumberFormatException unreadable) {
            return true;
        }
    }

    private static Object lock(String key) {
        return LOCKS[Math.floorMod(key.hashCode(), LOCKS.length)];
    }
}

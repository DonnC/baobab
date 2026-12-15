package com.baobab.core.cache;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.TenantContext;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Caches in this server's memory. Each region holds a limited number of entries and a limited amount of text; the
 * least recently used ones make room for new ones, and expired ones are cleared about once a minute while the region
 * is in use. Other servers are not told of a change: there, an entry can be stale until it expires.
 */
public class InMemoryBaobabCacheManager implements BaobabCacheManager {
    public static final int DEFAULT_MAX_ENTRIES = 10_000;
    public static final int DEFAULT_MAX_SIZE_MB = 64;
    private static final Duration SWEEP_INTERVAL = Duration.ofMinutes(1);

    private final Map<String, Region> regions = new ConcurrentHashMap<>();
    private final int maxEntries;
    private final long maxSize;
    private final Supplier<Instant> clock;

    public InMemoryBaobabCacheManager() {
        this(DEFAULT_MAX_ENTRIES, DEFAULT_MAX_SIZE_MB * 1024L * 1024L);
    }

    /** Limits for each region: how many entries, and how many characters or bytes of text and binary values. */
    public InMemoryBaobabCacheManager(int maxEntries, long maxSize) {
        this(maxEntries, maxSize, Instant::now);
    }

    InMemoryBaobabCacheManager(int maxEntries, long maxSize, Supplier<Instant> clock) {
        if (maxEntries < 1 || maxSize < 1) {
            throw new BaobabConfigurationException("The cache limits must be at least 1.");
        }
        this.maxEntries = maxEntries;
        this.maxSize = maxSize;
        this.clock = clock;
    }

    @Override
    public BaobabCacheRegion region(String name, CacheScope scope) {
        return regions.computeIfAbsent(scope.name() + ":" + name, ignored -> new Region(scope));
    }

    /** Entries held across all regions, expired ones not yet cleared included. */
    int entries() {
        return regions.values().stream().mapToInt(Region::count).sum();
    }

    private final class Region implements BaobabCacheRegion {
        private final CacheScope scope;
        /** In order of last use; every access holds this region's lock. */
        private final LinkedHashMap<String, CacheEntry> values = new LinkedHashMap<>(16, 0.75f, true);
        private long size;
        private Instant nextSweep = clock.get().plus(SWEEP_INTERVAL);

        private Region(CacheScope scope) {
            this.scope = scope;
        }

        @Override
        public Optional<Object> get(String key) {
            String scopedKey = scopedKey(key);
            synchronized (this) {
                sweep();
                CacheEntry entry = values.get(scopedKey);
                if (entry == null) {
                    return Optional.empty();
                }
                if (entry.expired(clock.get())) {
                    remove(scopedKey);
                    return Optional.empty();
                }
                return Optional.ofNullable(entry.value());
            }
        }

        @Override
        public void put(String key, Object value) {
            put(key, value, null);
        }

        @Override
        public void put(String key, Object value, Duration ttl) {
            String scopedKey = scopedKey(key);
            CacheEntry entry = new CacheEntry(value, ttl == null ? null : clock.get().plus(ttl), sizeOf(value));
            synchronized (this) {
                sweep();
                remove(scopedKey);
                if (entry.size() > maxSize) {
                    return;
                }
                values.put(scopedKey, entry);
                size += entry.size();
                Iterator<CacheEntry> oldest = values.values().iterator();
                while (values.size() > maxEntries || size > maxSize) {
                    size -= oldest.next().size();
                    oldest.remove();
                }
            }
        }

        @Override
        public void evict(String key) {
            String scopedKey = scopedKey(key);
            synchronized (this) {
                remove(scopedKey);
            }
        }

        @Override
        public void evictEverywhere(String key) {
            if (scope == CacheScope.GLOBAL) {
                evict(key);
                return;
            }
            // Tenant keys are "<tenant>:<key>". Removing an unrelated entry that happens to share the ending only
            // costs a reload, so the suffix is enough.
            removeIf(entry -> entry.getKey().endsWith(":" + key));
        }

        @Override
        public void clear() {
            String prefix = scope == CacheScope.GLOBAL ? "" : TenantContext.requireTenantId() + ":";
            removeIf(entry -> entry.getKey().startsWith(prefix));
        }

        private synchronized int count() {
            return values.size();
        }

        private void sweep() {
            Instant now = clock.get();
            if (now.isBefore(nextSweep)) {
                return;
            }
            nextSweep = now.plus(SWEEP_INTERVAL);
            removeIf(entry -> entry.getValue().expired(now));
        }

        private void remove(String scopedKey) {
            CacheEntry removed = values.remove(scopedKey);
            if (removed != null) {
                size -= removed.size();
            }
        }

        private synchronized void removeIf(Predicate<Map.Entry<String, CacheEntry>> condition) {
            for (Iterator<Map.Entry<String, CacheEntry>> entries = values.entrySet().iterator(); entries.hasNext(); ) {
                Map.Entry<String, CacheEntry> entry = entries.next();
                if (condition.test(entry)) {
                    size -= entry.getValue().size();
                    entries.remove();
                }
            }
        }

        private String scopedKey(String key) {
            return scope == CacheScope.GLOBAL ? key : TenantContext.requireTenantId() + ":" + key;
        }
    }

    /** Objects other than text and bytes count only as entries: their memory is not known. */
    private static long sizeOf(Object value) {
        if (value instanceof CharSequence text) {
            return text.length();
        }
        return value instanceof byte[] bytes ? bytes.length : 0;
    }

    private record CacheEntry(Object value, Instant expiresAt, long size) {
        boolean expired(Instant now) {
            return expiresAt != null && now.isAfter(expiresAt);
        }
    }
}

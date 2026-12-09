package com.baobab.core.cache;

import com.baobab.core.security.TenantContext;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryBaobabCacheManager implements BaobabCacheManager {

    private final Map<String, BaobabCacheRegion> regions = new ConcurrentHashMap<>();

    @Override
    public BaobabCacheRegion region(String name, CacheScope scope) {
        String regionKey = scope.name() + ":" + name;
        return regions.computeIfAbsent(regionKey, ignored -> new InMemoryBaobabCacheRegion(scope));
    }

    private static final class InMemoryBaobabCacheRegion implements BaobabCacheRegion {
        private final CacheScope scope;
        private final Map<String, CacheEntry> values = new ConcurrentHashMap<>();

        private InMemoryBaobabCacheRegion(CacheScope scope) {
            this.scope = scope;
        }

        @Override
        public Optional<Object> get(String key) {
            String scopedKey = scopedKey(key);
            CacheEntry entry = values.get(scopedKey);
            if (entry == null) {
                return Optional.empty();
            }
            if (entry.expiresAt() != null && Instant.now().isAfter(entry.expiresAt())) {
                values.remove(scopedKey);
                return Optional.empty();
            }
            return Optional.ofNullable(entry.value());
        }

        @Override
        public void put(String key, Object value) {
            values.put(scopedKey(key), new CacheEntry(value, null));
        }

        @Override
        public void put(String key, Object value, Duration ttl) {
            Instant expiresAt = ttl == null ? null : Instant.now().plus(ttl);
            values.put(scopedKey(key), new CacheEntry(value, expiresAt));
        }

        @Override
        public void evict(String key) {
            values.remove(scopedKey(key));
        }

        @Override
        public void evictEverywhere(String key) {
            if (scope == CacheScope.GLOBAL) {
                values.remove(key);
                return;
            }
            // Tenant keys are "<tenant>:<key>". Removing an unrelated entry that happens to share the ending only
            // costs a reload, so the suffix is enough.
            values.keySet().removeIf(scopedKey -> scopedKey.endsWith(":" + key));
        }

        @Override
        public void clear() {
            if (scope == CacheScope.GLOBAL) {
                values.clear();
                return;
            }
            String tenantPrefix = TenantContext.requireTenantId() + ":";
            values.keySet().removeIf(key -> key.startsWith(tenantPrefix));
        }

        private String scopedKey(String key) {
            if (scope == CacheScope.GLOBAL) {
                return key;
            }
            return TenantContext.requireTenantId() + ":" + key;
        }
    }

    private record CacheEntry(Object value, Instant expiresAt) {
    }
}

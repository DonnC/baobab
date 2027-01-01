package com.baobab.core.cache;

import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

/**
 * The framework's caches stay in each server's memory, and every eviction and clear is repeated on the site's other
 * servers through a site event. A change made on one server is then seen at once on all of them, not only after the
 * cache's expiry. A server that misses an event (disconnected at that moment) still drops the entry at its expiry.
 */
public final class SiteWideCacheManager implements CacheManager {

    public static final String TOPIC = "baobab.cache-dropped";

    private final CacheManager local;
    private final BaobabSiteEvents events;
    private final Map<String, Cache> caches = new ConcurrentHashMap<>();

    public SiteWideCacheManager(CacheManager local, BaobabSiteEvents events) {
        this.local = local;
        this.events = events;
        events.subscribe(TOPIC, this::droppedElsewhere);
    }

    @Override
    public @Nullable Cache getCache(String name) {
        Cache cache = local.getCache(name);
        return cache == null ? null : caches.computeIfAbsent(name, n -> new Announcing(cache));
    }

    @Override
    public Collection<String> getCacheNames() {
        return local.getCacheNames();
    }

    private void droppedElsewhere(SiteEvent event) {
        if (event.fromHere()) return;
        Cache cache = local.getCache(String.valueOf(event.data().get("cache")));
        if (cache == null) return;
        Object key = event.data().get("key") instanceof Map<?, ?> text ? CacheKeyText.read(text) : null;
        if (key == null) cache.clear();
        else cache.evict(key);
    }

    private void announce(String cache, @Nullable Object key) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("cache", cache);
        if (key != null) {
            Map<String, Object> text = CacheKeyText.write(key);
            if (text != null) data.put("key", text);
        }
        events.publishSiteWide(TOPIC, data);
    }

    /** A cache that tells the other servers when it drops entries. */
    private final class Announcing implements Cache {

        private final Cache cache;

        Announcing(Cache cache) {
            this.cache = cache;
        }

        @Override
        public String getName() {
            return cache.getName();
        }

        @Override
        public Object getNativeCache() {
            return cache.getNativeCache();
        }

        @Override
        public @Nullable ValueWrapper get(Object key) {
            return cache.get(key);
        }

        @Override
        public <T> @Nullable T get(Object key, @Nullable Class<T> type) {
            return cache.get(key, type);
        }

        @Override
        public <T> @Nullable T get(Object key, Callable<T> loader) {
            return cache.get(key, loader);
        }

        @Override
        public @Nullable CompletableFuture<?> retrieve(Object key) {
            return cache.retrieve(key);
        }

        @Override
        public <T> CompletableFuture<T> retrieve(Object key, Supplier<CompletableFuture<T>> loader) {
            return cache.retrieve(key, loader);
        }

        @Override
        public void put(Object key, @Nullable Object value) {
            cache.put(key, value);
        }

        @Override
        public @Nullable ValueWrapper putIfAbsent(Object key, @Nullable Object value) {
            return cache.putIfAbsent(key, value);
        }

        @Override
        public void evict(Object key) {
            cache.evict(key);
            announce(getName(), key);
        }

        @Override
        public boolean evictIfPresent(Object key) {
            boolean was = cache.evictIfPresent(key);
            announce(getName(), key);
            return was;
        }

        @Override
        public void clear() {
            cache.clear();
            announce(getName(), null);
        }

        @Override
        public boolean invalidate() {
            boolean had = cache.invalidate();
            announce(getName(), null);
            return had;
        }
    }
}

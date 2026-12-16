package com.baobab.core.cache;

import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.SimpleKey;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Adds the current workspace to every key. */
final class WorkspaceCache implements Cache {

    private final Cache cache;
    private final Supplier<String> workspace;

    WorkspaceCache(Cache cache, Supplier<String> workspace) {
        this.cache = cache;
        this.workspace = workspace;
    }

    private Object scoped(Object key) {
        return new SimpleKey(workspace.get(), key);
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
    public ValueWrapper get(Object key) {
        return cache.get(scoped(key));
    }

    @Override
    public <T> T get(Object key, Class<T> type) {
        return cache.get(scoped(key), type);
    }

    @Override
    public <T> T get(Object key, Callable<T> loader) {
        return cache.get(scoped(key), loader);
    }

    @Override
    public CompletableFuture<?> retrieve(Object key) {
        return cache.retrieve(scoped(key));
    }

    @Override
    public <T> CompletableFuture<T> retrieve(Object key, Supplier<CompletableFuture<T>> loader) {
        return cache.retrieve(scoped(key), loader);
    }

    @Override
    public void put(Object key, Object value) {
        cache.put(scoped(key), value);
    }

    @Override
    public ValueWrapper putIfAbsent(Object key, Object value) {
        return cache.putIfAbsent(scoped(key), value);
    }

    @Override
    public void evict(Object key) {
        cache.evict(scoped(key));
    }

    @Override
    public boolean evictIfPresent(Object key) {
        return cache.evictIfPresent(scoped(key));
    }

    @Override
    public void clear() {
        cache.clear();
    }

    @Override
    public boolean invalidate() {
        return cache.invalidate();
    }
}

package com.baobab.core.cache;

import com.baobab.core.security.TenantContext;
import com.baobab.core.exception.BaobabConfigurationException;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.CacheOperationInvocationContext;
import org.springframework.cache.interceptor.CacheResolver;

import java.util.Collection;
import java.util.List;

/**
 * Spring's caches, kept separate for each workspace. {@code @Cacheable} and the other cache annotations use
 * {@link #workspace}, whatever key they name. To share a cache between workspaces, name Spring's cache manager:
 * {@code @Cacheable(cacheNames = "rates", cacheManager = "cacheManager")}.
 */
public class BaobabCaches implements CacheResolver {

    private final CacheManager cacheManager;

    public BaobabCaches(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    /**
     * The current workspace's entries in a cache. Clearing it clears the cache for every workspace, as for a change
     * that applies to all of them.
     */
    public Cache workspace(String name) {
        return new WorkspaceCache(shared(name), TenantContext::requireTenantId);
    }

    /** A cache whose entries are the same for every workspace. */
    public Cache shared(String name) {
        Cache cache = cacheManager.getCache(name);
        if (cache == null) {
            throw new BaobabConfigurationException("There is no cache named " + name + ".");
        }
        return cache;
    }

    @Override
    public Collection<? extends Cache> resolveCaches(CacheOperationInvocationContext<?> context) {
        return context.getOperation().getCacheNames().stream().map(this::workspace).toList();
    }
}

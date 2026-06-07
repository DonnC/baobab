package com.baobab.core.cache;

public interface BaobabCacheManager {

    default BaobabCacheRegion region(String name) {
        return region(name, CacheScope.TENANT);
    }

    BaobabCacheRegion region(String name, CacheScope scope);
}

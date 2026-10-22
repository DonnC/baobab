package com.baobab.core.cache;

import java.time.Duration;
import java.util.Optional;

public interface BaobabCacheRegion {

    Optional<Object> get(String key);

    default <T> Optional<T> get(String key, Class<T> type) {
        return get(key).map(type::cast);
    }

    void put(String key, Object value);

    void put(String key, Object value, Duration ttl);

    void evict(String key);

    void clear();
}

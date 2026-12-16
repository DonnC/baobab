package com.baobab.server.config;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.utils.BaobabConstants;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.cache.autoconfigure.CacheManagerCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.interceptor.CacheResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Spring Boot sets up the caches, with Caffeine unless {@code spring.cache.*} says otherwise. This adds the limits and
 * keeps workspaces apart.
 */
@Configuration
@EnableCaching
@EnableConfigurationProperties(BaobabCacheProperties.class)
public class BaobabCacheConfiguration {

    private static final Duration AUTOMATION_CATALOG_TTL = Duration.ofSeconds(10);

    @Bean
    public Caffeine<Object, Object> baobabCacheLimits(BaobabCacheProperties properties) {
        return limits(properties, properties.ttl());
    }

    @Bean
    public CacheManagerCustomizer<CaffeineCacheManager> baobabAutomationCatalogCache(BaobabCacheProperties properties) {
        return manager -> manager.registerCustomCache(BaobabConstants.CacheRegions.AUTOMATION_CATALOG,
                limits(properties, AUTOMATION_CATALOG_TTL).build());
    }

    @Bean
    public BaobabCaches baobabCaches(CacheManager cacheManager) {
        return new BaobabCaches(cacheManager);
    }

    @Bean
    public CachingConfigurer baobabCachingConfigurer(ObjectProvider<BaobabCaches> caches) {
        return new CachingConfigurer() {
            @Override
            public CacheResolver cacheResolver() {
                return caches.getObject();
            }
        };
    }

    /**
     * Caffeine limits either entries or size. An entry therefore weighs at least its share of the size, so that a
     * cache holds neither more entries nor more text than allowed.
     */
    static Caffeine<Object, Object> limits(BaobabCacheProperties properties, Duration ttl) {
        long maxSize = properties.maxSize().toBytes();
        long share = maxSize / properties.maxEntries();
        return Caffeine.newBuilder()
                .maximumWeight(maxSize)
                .weigher((key, value) -> (int) Math.min(Integer.MAX_VALUE, Math.max(share, sizeOf(value))))
                .expireAfterWrite(ttl);
    }

    /** Objects other than text and bytes count only as entries: their memory is not known. */
    private static long sizeOf(Object value) {
        return switch (value) {
            case CharSequence text -> text.length();
            case byte[] bytes -> bytes.length;
            default -> 0;
        };
    }
}

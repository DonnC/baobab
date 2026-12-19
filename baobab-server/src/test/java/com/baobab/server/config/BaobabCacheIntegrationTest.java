package com.baobab.server.config;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.github.benmanes.caffeine.cache.Cache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabCacheIntegrationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheAutoConfiguration.class))
            .withUserConfiguration(BaobabCacheConfiguration.class)
            .withBean(Rates.class);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void cachedMethodsAreKeptApartByWorkspaceEvenWithTheirOwnKey() {
        context.run(beans -> {
            Rates rates = beans.getBean(Rates.class);
            enter("tenant-a");
            assertThat(rates.rate("USD")).isEqualTo("tenant-a 1");
            assertThat(rates.rate("USD")).isEqualTo("tenant-a 1");
            enter("tenant-b");
            assertThat(rates.rate("USD")).isEqualTo("tenant-b 2");
            assertThat(rates.shared("USD")).isEqualTo("tenant-b 3");
            enter("tenant-a");
            assertThat(rates.shared("USD")).isEqualTo("tenant-b 3");
        });
    }

    @Test
    void aCacheHoldsNoMoreEntriesOrTextThanAllowed() {
        context.withPropertyValues("baobab.cache.max-entries=10", "baobab.cache.max-size=1000B").run(beans -> {
            enter("tenant-a");
            BaobabCaches caches = beans.getBean(BaobabCaches.class);
            for (int i = 0; i < 100; i++) caches.workspace("small").put("k" + i, i);
            for (int i = 0; i < 100; i++) caches.workspace("long").put("k" + i, "x".repeat(400));

            assertThat(entries(caches, "small")).isEqualTo(10);
            assertThat(entries(caches, "long")).isEqualTo(2);
        });
    }

    @Test
    void botRegistrationsExpireSooner() {
        context.run(beans -> {
            Cache<?, ?> registrations = (Cache<?, ?>) beans.getBean(BaobabCaches.class)
                    .shared(BaobabConstants.CacheRegions.AUTOMATION_CATALOG).getNativeCache();
            assertThat(registrations.policy().expireAfterWrite().orElseThrow().getExpiresAfter()).hasSeconds(10);
        });
    }

    @Test
    void anotherCacheManagerTakesOverAsInAnySpringApplication() {
        context.withBean(CacheManager.class, ConcurrentMapCacheManager::new).run(beans -> {
            enter("tenant-a");
            assertThat(beans.getBean(Rates.class).rate("USD")).isEqualTo("tenant-a 1");
            assertThat(beans.getBean(ConcurrentMapCacheManager.class).getCacheNames()).contains("rates");
        });
    }

    private static long entries(BaobabCaches caches, String name) {
        Cache<?, ?> cache = (Cache<?, ?>) caches.shared(name).getNativeCache();
        cache.cleanUp();
        return cache.estimatedSize();
    }

    private static void enter(String tenant) {
        TenantContext.setCurrent(new TenantExecution(tenant, "alice", Set.of("Admin"), false));
    }

    static class Rates {
        private final AtomicInteger calls = new AtomicInteger();

        @Cacheable(cacheNames = "rates", key = "#currency")
        public String rate(String currency) {
            return TenantContext.requireTenantId() + " " + calls.incrementAndGet();
        }

        @Cacheable(cacheNames = "shared-rates", cacheManager = "cacheManager")
        public String shared(String currency) {
            return TenantContext.requireTenantId() + " " + calls.incrementAndGet();
        }
    }
}

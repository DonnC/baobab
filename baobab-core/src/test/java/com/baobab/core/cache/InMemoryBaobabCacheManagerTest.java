package com.baobab.core.cache;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryBaobabCacheManagerTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldKeepTenantScopedEntriesIsolated() {
        InMemoryBaobabCacheManager cacheManager = new InMemoryBaobabCacheManager();
        BaobabCacheRegion region = cacheManager.region("docs", CacheScope.TENANT);

        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Admin"), false));
        region.put("Task:TASK-1", "alpha");

        TenantContext.setCurrent(new TenantExecution("tenant-b", "bob", Set.of("Admin"), false));
        assertThat(region.get("Task:TASK-1")).isEmpty();

        region.put("Task:TASK-1", "beta");

        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Admin"), false));
        assertThat(region.get("Task:TASK-1")).contains("alpha");
    }

    @Test
    void evictEverywhereRemovesTheKeyForEveryTenantAndKeepsOtherKeys() {
        BaobabCacheRegion region = new InMemoryBaobabCacheManager().region("forms", CacheScope.TENANT);
        for (String tenant : new String[]{"tenant-a", "tenant-b"}) {
            TenantContext.setCurrent(new TenantExecution(tenant, "alice", Set.of("Admin"), false));
            region.put("User", tenant + "-user-form");
            region.put("Role", tenant + "-role-form");
        }

        region.evictEverywhere("User");

        for (String tenant : new String[]{"tenant-a", "tenant-b"}) {
            TenantContext.setCurrent(new TenantExecution(tenant, "alice", Set.of("Admin"), false));
            assertThat(region.get("User")).isEmpty();
            assertThat(region.get("Role")).contains(tenant + "-role-form");
        }
    }

    @Test
    void shouldExpireEntriesAfterTtl() throws InterruptedException {
        InMemoryBaobabCacheManager cacheManager = new InMemoryBaobabCacheManager();
        BaobabCacheRegion region = cacheManager.region("runtime", CacheScope.GLOBAL);

        region.put("engine:status", "up", Duration.ofMillis(20));
        assertThat(region.get("engine:status")).contains("up");

        Thread.sleep(30);

        assertThat(region.get("engine:status")).isEmpty();
    }

    @Test
    void theLeastRecentlyUsedEntriesMakeRoomForNewOnes() {
        BaobabCacheRegion region = new InMemoryBaobabCacheManager(3, 1000).region("docs", CacheScope.GLOBAL);
        region.put("a", 1);
        region.put("b", 2);
        region.put("c", 3);
        region.get("a");
        region.put("d", 4);

        assertThat(region.get("b")).isEmpty();
        assertThat(region.get("a")).contains(1);
        assertThat(region.get("c")).contains(3);
        assertThat(region.get("d")).contains(4);
    }

    @Test
    void longTextsCountBySize() {
        BaobabCacheRegion region = new InMemoryBaobabCacheManager(100, 10).region("docs", CacheScope.GLOBAL);
        region.put("a", "12345");
        region.put("b", "12345");
        region.put("c", "123");
        assertThat(region.get("a")).isEmpty();
        assertThat(region.get("b")).contains("12345");

        region.put("b", "1");
        region.put("d", "123456");
        assertThat(region.get("b")).contains("1");
        assertThat(region.get("c")).contains("123");

        region.put("c", "longer than the whole cache");
        assertThat(region.get("c")).isEmpty();
        assertThat(region.get("d")).contains("123456");
    }

    @Test
    void expiredEntriesGoWithoutBeingReadAgain() {
        java.util.concurrent.atomic.AtomicReference<java.time.Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.parse("2026-12-15T00:00:00Z"));
        InMemoryBaobabCacheManager manager = new InMemoryBaobabCacheManager(100, 1000, now::get);
        BaobabCacheRegion region = manager.region("docs", CacheScope.GLOBAL);
        region.put("short", "x", Duration.ofMinutes(5));
        region.put("kept", "y");
        now.set(now.get().plus(Duration.ofMinutes(6)));
        region.get("kept");

        assertThat(manager.entries()).isEqualTo(1);
    }
}
